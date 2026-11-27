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
using NAudio.CoreAudioApi;
using NAudio.Wave;
using NAudio.Wave.SampleProviders;
using Forms = System.Windows.Forms;
using Application = System.Windows.Application;
using Clipboard = System.Windows.Clipboard;
using WpfColor = System.Windows.Media.Color;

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
        InitializeTrayIcon();
        LoadLocalIpAddress();
        LoadOutputDevices();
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
            Text = "LAN Audio Stream",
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
        Hide();
        ShowInTaskbar = false;

        if (!_shownTrayTipOnce && _trayIcon != null)
        {
            _shownTrayTipOnce = true;
            _trayIcon.ShowBalloonTip(
                2000,
                "LAN Audio Stream",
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
    }

    private void ExitApplication()
    {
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
    }

    private void EqToggle_Changed(object sender, RoutedEventArgs e)
    {
        _eqEnabled = ChkEqEnabled.IsChecked == true;
        if (_equalizer != null)
        {
            _equalizer.IsEnabled = _eqEnabled;
        }

        TxtEqState.Text = _eqEnabled ? "فعال" : "خاموش";
        TxtEqState.Foreground = new SolidColorBrush(_eqEnabled
            ? WpfColor.FromRgb(52, 211, 153)
            : WpfColor.FromRgb(107, 114, 128));

        if (_eqEnabled && EqBodyPanel.Visibility != Visibility.Visible)
        {
            EqBodyPanel.Visibility = Visibility.Visible;
            TxtEqArrow.Text = "▾";
        }
    }

    private void EqSlider_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (_isUpdatingSliders || sender is not Slider slider) return;
        if (!int.TryParse(slider.Tag?.ToString(), out int band)) return;

        float gain = (float)Math.Round(slider.Value, 1);
        _eqGains[band] = gain;
        UpdateEqLabel(band, gain);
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
                UpdateEqLabel(i, values[i]);
            }
        }
        finally
        {
            _isUpdatingSliders = false;
        }

        _equalizer?.SetAllGains(_eqGains);
    }

    private void UpdateEqLabel(int band, float gain)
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
    }


    private void Mode_Changed(object sender, RoutedEventArgs e)
    {
        if (SenderPanel == null || ReceiverPanel == null || BtnToggle == null) return;

        bool isSender = RbSender.IsChecked == true;
        SenderPanel.Visibility = isSender ? Visibility.Visible : Visibility.Collapsed;
        ReceiverPanel.Visibility = isSender ? Visibility.Collapsed : Visibility.Visible;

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

        Clipboard.SetText(TxtLocalIp.Text);
        BtnCopyIp.Content = "کپی شد ✓";
        await Task.Delay(1400);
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

        Dispatcher.BeginInvoke(() =>
        {
            double maxWidth = 340;
            VuBar.Width = Math.Clamp(level * maxWidth * 1.35, 0, maxWidth);
        });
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
            BtnToggle.Content = "توقف";
            BtnToggle.Background = new SolidColorBrush(WpfColor.FromRgb(239, 68, 68));
            StatusDot.Fill = new SolidColorBrush(WpfColor.FromRgb(16, 185, 129));
            if (_trayToggleItem != null) _trayToggleItem.Text = "توقف انتقال صدا";
            if (_trayIcon != null) _trayIcon.Text = "LAN Audio Stream (فعال)";
        }
        else
        {
            string label = RbSender.IsChecked == true ? "شروع ارسال صدا" : "شروع دریافت صدا";
            BtnToggle.Content = label;
            BtnToggle.Background = new SolidColorBrush(WpfColor.FromRgb(59, 130, 246));
            StatusDot.Fill = new SolidColorBrush(WpfColor.FromRgb(107, 114, 128));
            TxtStatus.Text = "متوقف شد";
            if (_trayToggleItem != null) _trayToggleItem.Text = label;
            if (_trayIcon != null) _trayIcon.Text = "LAN Audio Stream";
        }
    }
}
