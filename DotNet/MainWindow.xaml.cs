using System.Buffers.Binary;
using System.Drawing;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Threading.Channels;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Shapes;
using System.Windows.Threading;
using NAudio.CoreAudioApi;
using NAudio.Wave;
using NAudio.Wave.SampleProviders;
using Forms = System.Windows.Forms;
using Application = System.Windows.Application;
using Clipboard = System.Windows.Clipboard;
using Control = System.Windows.Controls.Control;
using WpfRectangle = System.Windows.Shapes.Rectangle;

namespace LanAudioStream;

public record AudioOutputDevice(string Id, string Name)
{
    public override string ToString() => Name;
}

public partial class MainWindow : Window
{
    private const uint StreamMagic = 0x4C415333;
    private const int HeaderSize = 16;
    private const int MaxChunkSize = 1024 * 1024;
    private const int PreBufferMs = 60;

    private bool _isRunning;
    private volatile bool _isWindowVisible = true;
    private long _lastVuUpdateTick;
    private int _copyResetVersion;

    // Edgerunners HUD Theme, FX & Zero-Layout-Thrash 20-Segment VU
    private bool _isLightTheme;
    private bool _fxEnabled = true;
    private const int VuSegmentCount = 20;
    private readonly WpfRectangle[] _vuSegments = new WpfRectangle[VuSegmentCount];
    private readonly ScaleTransform[] _vuSegmentScales = new ScaleTransform[VuSegmentCount];
    private readonly DispatcherTimer _vuDecayTimer;
    private float _vuTargetPeak;
    private float _vuDisplayLevel;
    private float _vuPeakHold;
    private int _vuPeakHoldTicks;


    private TcpClient? _tcpClient;
    private TcpListener? _tcpListener;
    private Channel<byte[]>? _sendChannel;


    private WasapiLoopbackCapture? _capture;
    private MMDevice? _activeOutputDevice;
    private WasapiOut? _waveOut;
    private BufferedWaveProvider? _waveProvider;
    private EqualizerSampleProvider? _equalizer;
    private CancellationTokenSource? _cts;
    private string? _selectedOutputDeviceId;


    private readonly float[] _eqGains = [0f, 0f, 0f, 0f, 0f];
    private bool _eqEnabled;
    private bool _isUpdatingSliders;


    private Forms.NotifyIcon? _trayIcon;
    private Forms.ToolStripMenuItem? _trayToggleItem;
    private bool _shownTrayTipOnce;

    public MainWindow()
    {
        InitializeComponent();

        _vuDecayTimer = new DispatcherTimer(DispatcherPriority.Render)
        {
            Interval = TimeSpan.FromMilliseconds(33)
        };
        _vuDecayTimer.Tick += VuDecayTimer_Tick;

        InitializeVuSegments();
        var prefs = CyberMotion.LoadPreferences();
        _isLightTheme = prefs.IsLightTheme;
        _fxEnabled = prefs.FxEnabled;
        ApplyTheme(_isLightTheme, animate: false);
        ApplyFxButtonState();

        Loaded += (_, _) =>
        {
            CyberMotion.StartGridDrift(GridDriftTx, _fxEnabled);
            TriggerSandevistanPulse();
        };

        InitializeTrayIcon();
        LoadLocalIpAddress();
        LoadOutputDevices();
    }

    private void InitializeVuSegments()
    {
        VuSegmentsGrid.Children.Clear();
        for (int i = 0; i < VuSegmentCount; i++)
        {
            var scale = new ScaleTransform(1.0, 1.0);
            var seg = new WpfRectangle
            {
                Margin = new Thickness(1.2, 0, 1.2, 0),
                Opacity = 0.20,
                RenderTransformOrigin = new System.Windows.Point(0.5, 1.0),
                RenderTransform = scale
            };
            seg.SetResourceReference(Shape.FillProperty, "HudVuDim");
            _vuSegments[i] = seg;
            _vuSegmentScales[i] = scale;
            VuSegmentsGrid.Children.Add(seg);
        }
    }

    private void ApplyTheme(bool isLight, bool animate)
    {
        _isLightTheme = isLight;
        var merged = Application.Current.Resources.MergedDictionaries;
        merged.Clear();
        merged.Add(new ResourceDictionary
        {
            Source = new Uri(isLight ? "Themes/CorpLight.xaml" : "Themes/NightCity.xaml", UriKind.Relative)
        });

        TxtThemeLabel.Text = isLight ? "CORP LIGHT" : "NIGHT CITY";
        TxtThemeLabel.SetResourceReference(TextBlock.ForegroundProperty, isLight ? "HudText" : "HudYellow");
        RenderVuSegments(_vuDisplayLevel, _vuPeakHold);
        UpdateStatusAndEqBrushes();
        if (animate) TriggerSandevistanPulse();
    }

    private void ApplyFxButtonState()
    {
        BtnFxToggle.Opacity = _fxEnabled ? 1.0 : 0.55;
        if (_fxEnabled)
        {
            BtnFxToggle.SetResourceReference(Control.ForegroundProperty, "HudCyan");
            BtnFxToggle.SetResourceReference(Control.BorderBrushProperty, "HudCyan");
            if (_isWindowVisible) CyberMotion.StartGridDrift(GridDriftTx, true);
        }
        else
        {
            BtnFxToggle.SetResourceReference(Control.ForegroundProperty, "HudHeaderBarMuted");
            BtnFxToggle.BorderBrush = System.Windows.Media.Brushes.Transparent;
            CyberMotion.StopGridDrift(GridDriftTx);
        }
    }

    private void TriggerSandevistanPulse()
    {
        if (!_isWindowVisible) return;
        CyberMotion.AnimateSandevistanSweep(SandySweep, SandySweepTx, ActualWidth, _fxEnabled);
        CyberMotion.AnimateGlitchTitle(TitleGlitchCyan, TitleCyanTx, TitleGlitchCrimson, TitleCrimsonTx, TitleBaseTx, _fxEnabled);
    }

    private void ThemeToggle_Click(object sender, RoutedEventArgs e)
    {
        ApplyTheme(!_isLightTheme, animate: true);
        CyberMotion.SavePreferences(new UiPreferences(_isLightTheme, _fxEnabled));
    }

    private void FxToggle_Click(object sender, RoutedEventArgs e)
    {
        _fxEnabled = !_fxEnabled;
        ApplyFxButtonState();
        CyberMotion.SavePreferences(new UiPreferences(_isLightTheme, _fxEnabled));
        if (_fxEnabled) TriggerSandevistanPulse();
    }

    private void UpdateStatusAndEqBrushes()
    {
        TxtEqState.SetResourceReference(TextBlock.ForegroundProperty, _eqEnabled ? "HudLime" : "HudMuted");
        if (_isRunning)
        {
            BtnToggle.SetResourceReference(Control.BackgroundProperty, "HudCtaRunBg");
            BtnToggle.SetResourceReference(Control.ForegroundProperty, "HudCtaRunFg");
            BtnToggle.SetResourceReference(Control.BorderBrushProperty, "HudCtaRunBorder");
            StatusDot.SetResourceReference(Shape.FillProperty, "HudLime");
            TxtTelemetryBadge.Text = "LIVE TCP";
            TxtTelemetryBadge.SetResourceReference(TextBlock.ForegroundProperty, "HudLime");
        }
        else
        {
            BtnToggle.SetResourceReference(Control.BackgroundProperty, "HudCtaIdleBg");
            BtnToggle.SetResourceReference(Control.ForegroundProperty, "HudCtaIdleFg");
            BtnToggle.SetResourceReference(Control.BorderBrushProperty, "HudCtaIdleBorder");
            StatusDot.SetResourceReference(Shape.FillProperty, "HudStatusIdle");
            TxtTelemetryBadge.Text = "STANDBY";
            TxtTelemetryBadge.SetResourceReference(TextBlock.ForegroundProperty, "HudMuted");
        }
    }

    private void InitializeTrayIcon()
    {
        Icon? appIcon = null;
        try
        {
            var streamInfo = Application.GetResourceStream(new Uri("pack://application:,,,/app.ico"));
            if (streamInfo != null)
            {
                appIcon = new Icon(streamInfo.Stream);
            }
        }
        catch { }

        var menu = new Forms.ContextMenuStrip();

        var showItem = new Forms.ToolStripMenuItem("نمایش برنامه");
        showItem.Click += (_, _) => Dispatcher.Invoke(RestoreFromTray);

        _trayToggleItem = new Forms.ToolStripMenuItem("شروع انتقال صدا");
        _trayToggleItem.Click += (_, _) => Dispatcher.Invoke(() => BtnToggle_Click(this, new RoutedEventArgs()));

        var exitItem = new Forms.ToolStripMenuItem("خروج کامل");
        exitItem.Click += (_, _) => Dispatcher.Invoke(ExitApplication);

        menu.Items.Add(showItem);
        menu.Items.Add(_trayToggleItem);
        menu.Items.Add(new Forms.ToolStripSeparator());
        menu.Items.Add(exitItem);

        _trayIcon = new Forms.NotifyIcon
        {
            Icon = appIcon ?? SystemIcons.Application,
            Text = "GGSound",
            Visible = true,
            ContextMenuStrip = menu
        };

        _trayIcon.MouseClick += (_, e) =>
        {
            if (e.Button == Forms.MouseButtons.Left)
            {
                Dispatcher.Invoke(() =>
                {
                    if (_isWindowVisible) MinimizeToTray();
                    else RestoreFromTray();
                });
            }
        };
    }

    private void MinimizeToTray()
    {
        _isWindowVisible = false;
        _vuDecayTimer.Stop();
        CyberMotion.StopGridDrift(GridDriftTx);
        Hide();
        ShowInTaskbar = false;

        if (!_shownTrayTipOnce && _trayIcon != null)
        {
            _shownTrayTipOnce = true;
            _trayIcon.ShowBalloonTip(
                2000,
                "GGSound",
                "برنامه در پس‌زمینه (گوشه تسکبار) فعال است. برای باز کردن روی آیکون کلیک کنید.",
                Forms.ToolTipIcon.Info);
        }
    }

    private void RestoreFromTray()
    {
        _isWindowVisible = true;
        ShowInTaskbar = true;
        Show();
        WindowState = WindowState.Normal;
        Activate();
        CyberMotion.StartGridDrift(GridDriftTx, _fxEnabled);
        if (_isRunning) _vuDecayTimer.Start();
    }

    private void ExitApplication()
    {
        _vuDecayTimer.Stop();
        CyberMotion.StopGridDrift(GridDriftTx);
        StopStreaming();
        if (_trayIcon != null)
        {
            _trayIcon.Visible = false;
            _trayIcon.Dispose();
            _trayIcon = null;
        }
        Close();
        Application.Current.Shutdown();
    }

    private void TitleBar_MouseDown(object sender, MouseButtonEventArgs e)
    {
        if (e.ChangedButton == MouseButton.Left) DragMove();
    }

    private void Minimize_Click(object sender, RoutedEventArgs e) => MinimizeToTray();

    private void Close_Click(object sender, RoutedEventArgs e) => ExitApplication();

    protected override void OnClosed(EventArgs e)
    {
        _vuDecayTimer.Stop();
        CyberMotion.StopGridDrift(GridDriftTx);
        StopStreaming();
        if (_trayIcon != null)
        {
            _trayIcon.Visible = false;
            _trayIcon.Dispose();
            _trayIcon = null;
        }
        base.OnClosed(e);
    }


    private void EqHeader_Click(object sender, MouseButtonEventArgs e)
    {
        bool isOpen = EqBodyPanel.Visibility == Visibility.Visible;
        EqBodyPanel.Visibility = isOpen ? Visibility.Collapsed : Visibility.Visible;
        TxtEqArrow.Text = isOpen ? "▸" : "▾";
        CyberMotion.AnimateRotate(EqArrowRotate, isOpen ? 90 : 0, _fxEnabled, 210);
        if (!isOpen) CyberMotion.AnimatePanelReveal(EqBodyPanel, _fxEnabled, fromY: -8, durationMs: 220);
    }

    private void EqToggle_Changed(object sender, RoutedEventArgs e)
    {
        _eqEnabled = ChkEqEnabled.IsChecked == true;
        if (_equalizer != null)
        {
            _equalizer.IsEnabled = _eqEnabled;
        }

        TxtEqState.Text = _eqEnabled ? "فعال" : "خاموش";
        TxtEqState.SetResourceReference(TextBlock.ForegroundProperty, _eqEnabled ? "HudLime" : "HudMuted");
        CyberMotion.AnimatePop(TxtEqState, _fxEnabled, 1.12, 180);

        if (_eqEnabled && EqBodyPanel.Visibility != Visibility.Visible)
        {
            EqBodyPanel.Visibility = Visibility.Visible;
            TxtEqArrow.Text = "▾";
            CyberMotion.AnimateRotate(EqArrowRotate, 0, _fxEnabled, 210);
            CyberMotion.AnimatePanelReveal(EqBodyPanel, _fxEnabled, fromY: -8, durationMs: 220);
        }
    }

    private void EqSlider_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (_isUpdatingSliders || sender is not Slider slider) return;
        if (!int.TryParse(slider.Tag?.ToString(), out int band)) return;

        float gain = (float)Math.Round(slider.Value, 1);
        _eqGains[band] = gain;
        UpdateEqLabel(band, gain, pop: true);
        _equalizer?.SetBandGain(band, gain);
    }

    private void EqPreset_Click(object sender, RoutedEventArgs e)
    {
        if (sender is not System.Windows.Controls.Button btn || btn.Tag is not string preset) return;

        float[] values = preset switch
        {
            "Bass"   => [7f, 4f, 0f, -1f, 0f],
            "Vocal"  => [-2f, 1f, 5f, 4f, 1f],
            "Rock"   => [5f, 2f, -1f, 3f, 5f],
            "Treble" => [-1f, 0f, 1f, 5f, 7f],
            _        => [0f, 0f, 0f, 0f, 0f],
        };

        ApplyEqGains(values);
        CyberMotion.AnimatePop(btn, _fxEnabled, 1.09, 170);

        if (preset != "Flat" && ChkEqEnabled.IsChecked != true)
        {
            ChkEqEnabled.IsChecked = true;
        }
    }

    private void ApplyEqGains(float[] values)
    {
        _isUpdatingSliders = true;
        try
        {
            Slider[] sliders = [SldEq0, SldEq1, SldEq2, SldEq3, SldEq4];
            for (int i = 0; i < 5; i++)
            {
                _eqGains[i] = values[i];
                sliders[i].Value = values[i];
                UpdateEqLabel(i, values[i], pop: true);
            }
        }
        finally
        {
            _isUpdatingSliders = false;
        }

        _equalizer?.SetAllGains(_eqGains);
    }

    private void UpdateEqLabel(int band, float gain, bool pop = false)
    {
        TextBlock? label = band switch
        {
            0 => TxtEq0,
            1 => TxtEq1,
            2 => TxtEq2,
            3 => TxtEq3,
            4 => TxtEq4,
            _ => null
        };
        if (label == null) return;

        string sign = gain > 0.05f ? "+" : "";
        label.Text = $"{sign}{gain:0.#} dB";
        label.SetResourceReference(TextBlock.ForegroundProperty,
            Math.Abs(gain) >= 6f ? "HudYellow" : "HudCyan");
        if (pop) CyberMotion.AnimatePop(label, _fxEnabled, 1.15, 160);
    }


    private void Mode_Changed(object sender, RoutedEventArgs e)
    {
        if (SenderPanel == null || ReceiverPanel == null || BtnToggle == null) return;

        bool isSender = RbSender.IsChecked == true;
        SenderPanel.Visibility = isSender ? Visibility.Visible : Visibility.Collapsed;
        ReceiverPanel.Visibility = isSender ? Visibility.Collapsed : Visibility.Visible;

        if (TxtModeCode != null) TxtModeCode.Text = isSender ? "TX UPLINK" : "RX DOWNLINK";

        if (IsLoaded)
        {
            CyberMotion.AnimatePanelReveal(isSender ? SenderPanel : ReceiverPanel, _fxEnabled, fromY: 10, durationMs: 250);
            TriggerSandevistanPulse();
        }

        if (!isSender)
        {
            LoadLocalIpAddress();
            if (CmbOutputDevices.Items.Count == 0) LoadOutputDevices();
        }

        if (!_isRunning)
        {
            string label = isSender ? "شروع ارسال صدا" : "شروع دریافت صدا";
            BtnToggle.Content = label;
            if (_trayToggleItem != null) _trayToggleItem.Text = label;
        }
    }

    private static bool IsVirtualAdapter(NetworkInterface ni)
    {
        string text = $"{ni.Name} {ni.Description}".ToLowerInvariant();
        return text.Contains("vmware") ||
               text.Contains("virtual") ||
               text.Contains("vbox") ||
               text.Contains("hyper-v") ||
               text.Contains("vethernet") ||
               text.Contains("wsl") ||
               text.Contains("tap-") ||
               text.Contains("tun") ||
               text.Contains("vpn") ||
               text.Contains("tailscale") ||
               text.Contains("zerotier") ||
               text.Contains("hamachi");
    }

    private void LoadLocalIpAddress()
    {
        string bestIp = "یافت نشد";
        try
        {
            var candidates = new List<(string Ip, int Score)>();

            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up) continue;
                if (ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;

                var props = ni.GetIPProperties();
                bool hasGateway = props.GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork);
                bool isVirtual = IsVirtualAdapter(ni);
                bool isPhysicalType = ni.NetworkInterfaceType is NetworkInterfaceType.Wireless80211 or NetworkInterfaceType.Ethernet;

                int score = 0;
                if (!isVirtual) score += 100;
                if (hasGateway) score += 50;
                if (isPhysicalType) score += 20;

                foreach (var ua in props.UnicastAddresses)
                {
                    if (ua.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(ua.Address))
                    {
                        candidates.Add((ua.Address.ToString(), score));
                    }
                }
            }

            if (candidates.Count > 0)
            {
                bestIp = candidates.OrderByDescending(c => c.Score).First().Ip;
            }
        }
        catch
        {
            bestIp = "خطا در خواندن IP";
        }

        TxtLocalIp.Text = bestIp;
    }

    private void LoadOutputDevices()
    {
        try
        {
            string? previousId = (CmbOutputDevices.SelectedItem as AudioOutputDevice)?.Id;
            var devices = new List<AudioOutputDevice>();

            using var enumerator = new MMDeviceEnumerator();
            string? defaultId = null;
            try
            {
                using var def = enumerator.GetDefaultAudioEndpoint(DataFlow.Render, Role.Multimedia);
                defaultId = def.ID;
            }
            catch { }

            foreach (var device in enumerator.EnumerateAudioEndPoints(DataFlow.Render, DeviceState.Active))
            {
                string label = device.ID == defaultId ? $"{device.FriendlyName} (پیش‌فرض)" : device.FriendlyName;
                devices.Add(new AudioOutputDevice(device.ID, label));
                device.Dispose();
            }

            CmbOutputDevices.ItemsSource = devices;

            var toSelect = devices.FirstOrDefault(d => d.Id == previousId)
                        ?? devices.FirstOrDefault(d => d.Id == defaultId)
                        ?? devices.FirstOrDefault();

            CmbOutputDevices.SelectedItem = toSelect;
        }
        catch (Exception ex)
        {
            TxtStatus.Text = $"خطا در خواندن خروجی‌های صدا: {ex.Message}";
        }
    }

    private void RefreshDevices_Click(object sender, RoutedEventArgs e)
    {
        LoadOutputDevices();
        LoadLocalIpAddress();
    }

    private async void CopyIp_Click(object sender, RoutedEventArgs e)
    {
        if (string.IsNullOrWhiteSpace(TxtLocalIp.Text) || !IPAddress.TryParse(TxtLocalIp.Text, out _)) return;

        int version = ++_copyResetVersion;
        Clipboard.SetText(TxtLocalIp.Text);
        BtnCopyIp.Content = "کپی شد";
        CyberMotion.AnimatePop(BtnCopyIp, _fxEnabled, 1.09, 170);
        await Task.Delay(1400);
        if (version == _copyResetVersion)
            BtnCopyIp.Content = "کپی IP";
    }

    private async void BtnToggle_Click(object sender, RoutedEventArgs e)
    {
        if (_isRunning)
            StopStreaming();
        else
            await StartStreamingAsync();
    }

    private async Task StartStreamingAsync()
    {
        if (!int.TryParse(TxtPort.Text, out int port) || port is < 1 or > 65535)
        {
            TxtStatus.Text = "پورت وارد شده معتبر نیست.";
            return;
        }

        try
        {
            _isRunning = true;
            SetUiRunningState(true);

            if (RbSender.IsChecked == true)
                await StartSenderAsync(TxtIp.Text.Trim(), port);
            else
                StartReceiver(port);
        }
        catch (Exception ex)
        {
            StopStreaming();
            TxtStatus.Text = $"خطا: {ex.Message}";
        }
    }

    private async Task StartSenderAsync(string targetIp, int port)
    {
        if (!IPAddress.TryParse(targetIp, out var ip))
            throw new InvalidOperationException("آی‌پی مقصد معتبر نیست.");

        TxtStatus.Text = $"در حال اتصال TCP به {targetIp}:{port}...";

        _cts = new CancellationTokenSource();
        var token = _cts.Token;

        var client = new TcpClient
        {
            NoDelay = true,
            SendBufferSize = 512 * 1024
        };

        using var connectTimeout = new CancellationTokenSource(TimeSpan.FromSeconds(5));
        using var linkedCts = CancellationTokenSource.CreateLinkedTokenSource(token, connectTimeout.Token);
        await client.ConnectAsync(ip, port, linkedCts.Token);

        _tcpClient = client;
        var stream = client.GetStream();

        _capture = new WasapiLoopbackCapture();
        var fmt = _capture.WaveFormat;

        bool isFloat = fmt.Encoding == WaveFormatEncoding.IeeeFloat ||
                       (fmt.Encoding == WaveFormatEncoding.Extensible && fmt.BitsPerSample == 32);

        int sampleRate = fmt.SampleRate;
        ushort channels = (ushort)fmt.Channels;
        ushort bitsPerSample = (ushort)fmt.BitsPerSample;
        ushort formatField = (ushort)(bitsPerSample | (isFloat ? 0x8000 : 0));

        byte[] header = new byte[HeaderSize];
        BinaryPrimitives.WriteUInt32LittleEndian(header.AsSpan(0, 4), StreamMagic);
        BinaryPrimitives.WriteInt32LittleEndian(header.AsSpan(4, 4), sampleRate);
        BinaryPrimitives.WriteUInt16LittleEndian(header.AsSpan(8, 2), channels);
        BinaryPrimitives.WriteUInt16LittleEndian(header.AsSpan(10, 2), formatField);
        BinaryPrimitives.WriteInt32LittleEndian(header.AsSpan(12, 4), fmt.BlockAlign);

        await stream.WriteAsync(header, token);

        TxtFormatInfo.Text = $"{sampleRate / 1000.0:0.#} kHz • {bitsPerSample}-bit {(isFloat ? "Float" : "PCM")} • {channels}ch";

        _sendChannel = Channel.CreateBounded<byte[]>(new BoundedChannelOptions(64)
        {
            SingleReader = true,
            SingleWriter = false,
            FullMode = BoundedChannelFullMode.DropOldest
        });

        var writer = _sendChannel.Writer;
        var reader = _sendChannel.Reader;

        _capture.DataAvailable += (_, e) =>
        {
            if (e.BytesRecorded <= 0 || !_isRunning) return;

            byte[] frame = new byte[4 + e.BytesRecorded];
            BinaryPrimitives.WriteInt32LittleEndian(frame.AsSpan(0, 4), e.BytesRecorded);
            Buffer.BlockCopy(e.Buffer, 0, frame, 4, e.BytesRecorded);
            writer.TryWrite(frame);

            float peak = CalculatePeak(e.Buffer, e.BytesRecorded, bitsPerSample, isFloat);
            UpdateVuMeter(peak);
        };

        _ = Task.Run(async () =>
        {
            try
            {
                await foreach (byte[] frame in reader.ReadAllAsync(token))
                {
                    await stream.WriteAsync(frame, token);
                }
            }
            catch (OperationCanceledException) { }
            catch (Exception ex)
            {
                Dispatcher.BeginInvoke(() =>
                {
                    if (_isRunning)
                    {
                        StopStreaming();
                        TxtStatus.Text = $"اتصال قطع شد: {ex.Message}";
                    }
                });
            }
        }, token);

        _capture.StartRecording();
        TxtStatus.Text = $"متصل به {targetIp}:{port} (TCP بدون افت کیفیت)";
    }

    private void StartReceiver(int port)
    {
        var selectedDevice = CmbOutputDevices.SelectedItem as AudioOutputDevice;
        if (selectedDevice == null)
            throw new InvalidOperationException("هیچ خروجی صدایی انتخاب نشده است.");

        _selectedOutputDeviceId = selectedDevice.Id;

        _tcpListener = new TcpListener(IPAddress.Any, port);
        _tcpListener.Start(1);

        _cts = new CancellationTokenSource();
        var token = _cts.Token;

        _ = Task.Run(async () =>
        {
            while (!token.IsCancellationRequested)
            {
                TcpClient? client = null;
                try
                {
                    Dispatcher.BeginInvoke(() =>
                    {
                        TxtStatus.Text = $"در انتظار اتصال TCP روی 0.0.0.0:{port}...";
                        TxtFormatInfo.Text = string.Empty;
                    });

                    client = await _tcpListener.AcceptTcpClientAsync(token);
                    client.NoDelay = true;
                    client.ReceiveBufferSize = 512 * 1024;
                    _tcpClient = client;

                    await HandleIncomingTcpClientAsync(client, token);
                }
                catch (OperationCanceledException) { break; }
                catch (ObjectDisposedException) { break; }
                catch (Exception ex)
                {
                    if (!token.IsCancellationRequested)
                    {
                        Dispatcher.BeginInvoke(() => TxtStatus.Text = $"اتصال فرستنده قطع شد ({ex.Message})");
                        await Task.Delay(500, token).ContinueWith(_ => { });
                    }
                }
                finally
                {
                    client?.Close();
                    client?.Dispose();
                    if (ReferenceEquals(_tcpClient, client)) _tcpClient = null;
                    CleanupReceiverAudioOnUiThread();
                    UpdateVuMeter(0, force: true);
                }
            }
        }, token);

        TxtStatus.Text = $"در انتظار اتصال TCP روی 0.0.0.0:{port}...";
    }

    private async Task HandleIncomingTcpClientAsync(TcpClient client, CancellationToken token)
    {
        using var stream = client.GetStream();

        byte[] header = new byte[HeaderSize];
        await stream.ReadExactlyAsync(header, token);

        uint magic = BinaryPrimitives.ReadUInt32LittleEndian(header.AsSpan(0, 4));
        if (magic != StreamMagic)
            throw new InvalidDataException("پروتکل فرستنده نامعتبر است.");

        int sampleRate = BinaryPrimitives.ReadInt32LittleEndian(header.AsSpan(4, 4));
        ushort channels = BinaryPrimitives.ReadUInt16LittleEndian(header.AsSpan(8, 2));
        ushort formatField = BinaryPrimitives.ReadUInt16LittleEndian(header.AsSpan(10, 2));

        bool isFloat = (formatField & 0x8000) != 0;
        int bitsPerSample = formatField & 0x7FFF;

        if (sampleRate <= 0 || channels is 0 or > 8 || bitsPerSample is not (16 or 24 or 32))
            throw new InvalidDataException("فرمت صوتی دریافتی پشتیبانی نمی‌شود.");

        InitializeReceiverAudioOnUiThread(sampleRate, channels, bitsPerSample, isFloat);

        byte[] lenBuf = new byte[4];
        byte[] audioBuf = new byte[65536];
        bool playbackStarted = false;

        while (!token.IsCancellationRequested)
        {
            await stream.ReadExactlyAsync(lenBuf, token);
            int chunkLen = BinaryPrimitives.ReadInt32LittleEndian(lenBuf);

            if (chunkLen <= 0 || chunkLen > MaxChunkSize)
                throw new InvalidDataException("اندازه بسته صوتی نامعتبر است.");

            if (chunkLen > audioBuf.Length)
                audioBuf = new byte[chunkLen];

            await stream.ReadExactlyAsync(audioBuf.AsMemory(0, chunkLen), token);

            var provider = _waveProvider;
            if (provider != null)
            {
                provider.AddSamples(audioBuf, 0, chunkLen);

                if (!playbackStarted && provider.BufferedDuration.TotalMilliseconds >= PreBufferMs)
                {
                    playbackStarted = true;
                    Dispatcher.Invoke(() => _waveOut?.Play());
                }

                float peak = CalculatePeak(audioBuf.AsSpan(0, chunkLen), bitsPerSample, isFloat);
                UpdateVuMeter(peak);
            }
        }
    }

    private void InitializeReceiverAudioOnUiThread(int sampleRate, int channels, int bitsPerSample, bool isFloat)
    {
        Dispatcher.Invoke(() =>
        {
            if (!_isRunning) return;

            CleanupReceiverAudioCore();

            WaveFormat incomingFormat = isFloat
                ? WaveFormat.CreateIeeeFloatWaveFormat(sampleRate, channels)
                : new WaveFormat(sampleRate, bitsPerSample, channels);

            var buffered = new BufferedWaveProvider(incomingFormat)
            {
                BufferDuration = TimeSpan.FromMilliseconds(400),
                DiscardOnBufferOverflow = true
            };

            using var enumerator = new MMDeviceEnumerator();
            MMDevice device = !string.IsNullOrEmpty(_selectedOutputDeviceId)
                ? enumerator.GetDevice(_selectedOutputDeviceId)
                : enumerator.GetDefaultAudioEndpoint(DataFlow.Render, Role.Multimedia);

            string deviceName = device.FriendlyName;
            WaveFormat deviceMix = device.AudioClient.MixFormat;

            ISampleProvider pipeline = buffered.ToSampleProvider();

            if (pipeline.WaveFormat.SampleRate != deviceMix.SampleRate)
            {
                pipeline = new WdlResamplingSampleProvider(pipeline, deviceMix.SampleRate);
            }

            if (pipeline.WaveFormat.Channels == 1 && deviceMix.Channels == 2)
            {
                pipeline = new MonoToStereoSampleProvider(pipeline);
            }
            else if (pipeline.WaveFormat.Channels == 2 && deviceMix.Channels == 1)
            {
                pipeline = new StereoToMonoSampleProvider(pipeline);
            }

            var eq = new EqualizerSampleProvider(pipeline, _eqGains, _eqEnabled);

            var waveOut = new WasapiOut(device, AudioClientShareMode.Shared, false, 50);
            waveOut.Init(eq);

            _activeOutputDevice = device;
            _waveProvider = buffered;
            _equalizer = eq;
            _waveOut = waveOut;

            TxtFormatInfo.Text = $"{sampleRate / 1000.0:0.#} kHz • {bitsPerSample}-bit {(isFloat ? "Float" : "PCM")} • {channels}ch";
            TxtStatus.Text = $"در حال پخش (TCP) روی: {deviceName}";
        });
    }

    private void CleanupReceiverAudioOnUiThread()
    {
        try
        {
            Dispatcher.Invoke(CleanupReceiverAudioCore);
        }
        catch { }
    }

    private void CleanupReceiverAudioCore()
    {
        _waveOut?.Stop();
        _waveOut?.Dispose();
        _waveOut = null;

        _activeOutputDevice?.Dispose();
        _activeOutputDevice = null;

        _equalizer = null;
        _waveProvider = null;
    }

    private static float CalculatePeak(ReadOnlySpan<byte> buffer, int bitsPerSample, bool isFloat)
    {
        float peak = 0;
        if (isFloat && bitsPerSample == 32)
        {
            for (int i = 0; i <= buffer.Length - 4; i += 4)
            {
                float abs = Math.Abs(BitConverter.ToSingle(buffer.Slice(i, 4)));
                if (abs > peak) peak = abs;
            }
        }
        else if (bitsPerSample == 16)
        {
            for (int i = 0; i <= buffer.Length - 2; i += 2)
            {
                float abs = Math.Abs(BinaryPrimitives.ReadInt16LittleEndian(buffer.Slice(i, 2)) / 32768f);
                if (abs > peak) peak = abs;
            }
        }
        return peak;
    }

    private static float CalculatePeak(byte[] buffer, int length, int bitsPerSample, bool isFloat) =>
        CalculatePeak(buffer.AsSpan(0, length), bitsPerSample, isFloat);

    private void StopStreaming()
    {
        _isRunning = false;
        _sendChannel?.Writer.TryComplete();
        _sendChannel = null;

        _cts?.Cancel();
        _cts?.Dispose();
        _cts = null;

        _capture?.StopRecording();
        _capture?.Dispose();
        _capture = null;

        try { _tcpListener?.Stop(); } catch { }
        _tcpListener = null;

        try { _tcpClient?.Close(); _tcpClient?.Dispose(); } catch { }
        _tcpClient = null;

        CleanupReceiverAudioCore();

        SetUiRunningState(false);
        UpdateVuMeter(0, force: true);
        TxtFormatInfo.Text = string.Empty;
    }

    private void UpdateVuMeter(float level, bool force = false)
    {
        if (!_isWindowVisible && !force) return;

        long now = Environment.TickCount64;
        if (!force && now - _lastVuUpdateTick < 33) return;
        _lastVuUpdateTick = now;

        _vuTargetPeak = Math.Clamp(level * 1.25f, 0f, 1f);
        if (force && _vuTargetPeak <= 0.001f)
        {
            Dispatcher.BeginInvoke(() =>
            {
                _vuDisplayLevel = 0f;
                _vuPeakHold = 0f;
                _vuPeakHoldTicks = 0;
                RenderVuSegments(0f, 0f);
            });
        }
    }

    private void VuDecayTimer_Tick(object? sender, EventArgs e)
    {
        if (!_isWindowVisible)
        {
            _vuDecayTimer.Stop();
            return;
        }

        float target = _isRunning ? _vuTargetPeak : 0f;
        // Fast attack, smooth exponential decay
        _vuDisplayLevel = target > _vuDisplayLevel
            ? _vuDisplayLevel + (target - _vuDisplayLevel) * 0.72f
            : _vuDisplayLevel * 0.80f;

        if (_vuDisplayLevel < 0.005f) _vuDisplayLevel = 0f;
        _vuTargetPeak *= 0.86f;

        if (_vuDisplayLevel >= _vuPeakHold)
        {
            _vuPeakHold = _vuDisplayLevel;
            _vuPeakHoldTicks = 14;
        }
        else if (_vuPeakHoldTicks > 0)
        {
            _vuPeakHoldTicks--;
        }
        else
        {
            _vuPeakHold = Math.Max(0f, _vuPeakHold - 0.032f);
        }

        RenderVuSegments(_vuDisplayLevel, _vuPeakHold);

        if (!_isRunning && _vuDisplayLevel <= 0.001f && _vuPeakHold <= 0.001f)
        {
            _vuDecayTimer.Stop();
        }
    }

    private void RenderVuSegments(float level, float peakHold)
    {
        int litCount = (int)Math.Round(level * VuSegmentCount);
        int peakIndex = peakHold > 0.03f ? Math.Clamp((int)Math.Ceiling(peakHold * VuSegmentCount) - 1, 0, VuSegmentCount - 1) : -1;

        for (int i = 0; i < VuSegmentCount; i++)
        {
            var seg = _vuSegments[i];
            var scale = _vuSegmentScales[i];
            if (seg == null) continue;

            bool isLit = i < litCount;
            bool isPeak = i == peakIndex;

            if (isLit || isPeak)
            {
                string key = i >= 17 ? "HudCrimson" : (i >= 13 ? "HudYellow" : "HudCyan");
                seg.SetResourceReference(Shape.FillProperty, key);
                seg.Opacity = isLit ? 1.0 : 0.85;
                scale.ScaleY = isLit ? 1.0 : 0.65;
            }
            else
            {
                seg.SetResourceReference(Shape.FillProperty, "HudVuDim");
                seg.Opacity = 0.25;
                scale.ScaleY = 0.55;
            }
        }

        int pct = (int)Math.Clamp(Math.Round(peakHold * 100f), 0, 100);
        TxtPeakReadout.Text = $"PK {pct:00}%";
        TxtPeakReadout.SetResourceReference(TextBlock.ForegroundProperty,
            pct >= 85 ? "HudCrimsonText" : (pct >= 65 ? "HudYellow" : "HudMuted"));
    }

    private void SetUiRunningState(bool running)
    {
        RbSender.IsEnabled = !running;
        RbReceiver.IsEnabled = !running;
        TxtIp.IsEnabled = !running;
        TxtPort.IsEnabled = !running;
        CmbOutputDevices.IsEnabled = !running;

        if (running)
        {
            BtnToggle.Content = "توقف استریم";
            if (_trayToggleItem != null) _trayToggleItem.Text = "توقف انتقال صدا";
            if (_trayIcon != null) _trayIcon.Text = "GGSound (فعال)";
            if (_isWindowVisible) _vuDecayTimer.Start();
        }
        else
        {
            string label = RbSender.IsChecked == true ? "شروع ارسال صدا" : "شروع دریافت صدا";
            BtnToggle.Content = label;
            TxtStatus.Text = "متوقف شد";
            if (_trayToggleItem != null) _trayToggleItem.Text = label;
            if (_trayIcon != null) _trayIcon.Text = "GGSound";
        }

        UpdateStatusAndEqBrushes();
        if (IsLoaded)
        {
            CyberMotion.AnimatePop(BtnToggle, _fxEnabled, 1.04, 190);
            TriggerSandevistanPulse();
        }
    }
}
