using System.IO;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Animation;
using Point = System.Windows.Point;

namespace LanAudioStream;

/// <summary>
/// Damped harmonic oscillator easing function for crisp, interruptible WPF spring motion.
/// Matches WinUI Composition spring tuning: DampingRatio ~0.85 (crisp) or ~0.65 (subtle overshoot).
/// </summary>
public sealed class SpringEase : EasingFunctionBase
{
    public static readonly DependencyProperty DampingRatioProperty =
        DependencyProperty.Register(nameof(DampingRatio), typeof(double), typeof(SpringEase), new PropertyMetadata(0.82));

    public static readonly DependencyProperty AngularFrequencyProperty =
        DependencyProperty.Register(nameof(AngularFrequency), typeof(double), typeof(SpringEase), new PropertyMetadata(16.0));

    public double DampingRatio
    {
        get => (double)GetValue(DampingRatioProperty);
        set => SetValue(DampingRatioProperty, value);
    }

    public double AngularFrequency
    {
        get => (double)GetValue(AngularFrequencyProperty);
        set => SetValue(AngularFrequencyProperty, value);
    }

    public SpringEase() { EasingMode = EasingMode.EaseOut; }

    public SpringEase(double dampingRatio, double angularFrequency = 16.0)
    {
        EasingMode = EasingMode.EaseOut;
        DampingRatio = dampingRatio;
        AngularFrequency = angularFrequency;
    }

    protected override double EaseInCore(double normalizedTime)
    {
        if (normalizedTime <= 0.0) return 0.0;
        if (normalizedTime >= 1.0) return 1.0;

        double z = Math.Clamp(DampingRatio, 0.15, 1.0);
        double w = Math.Max(4.0, AngularFrequency);
        double t = normalizedTime;

        if (z < 0.999)
        {
            double wd = w * Math.Sqrt(1.0 - z * z);
            double env = Math.Exp(-z * w * t);
            double val = 1.0 - env * (Math.Cos(wd * t) + (z * w / wd) * Math.Sin(wd * t));
            // Smoothly pin final tail so t=1 hits exactly 1.0 without jump
            double tail = t > 0.85 ? (t - 0.85) / 0.15 : 0.0;
            return val + (1.0 - val) * tail * tail;
        }
        else
        {
            double env = Math.Exp(-w * t);
            return 1.0 - env * (1.0 + w * t);
        }
    }

    protected override Freezable CreateInstanceCore() => new SpringEase(DampingRatio, AngularFrequency);
}

public sealed record UiPreferences(bool IsLightTheme, bool FxEnabled);

public static class CyberMotion
{
    private static readonly string PrefsDir =
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "GGSound");

    private static readonly string PrefsFile = Path.Combine(PrefsDir, "ui_prefs.ini");

    public static bool SystemAllowsMotion => SystemParameters.ClientAreaAnimation;

    public static UiPreferences LoadPreferences()
    {
        bool isLight = false;
        bool fx = SystemAllowsMotion;
        try
        {
            if (File.Exists(PrefsFile))
            {
                foreach (string raw in File.ReadAllLines(PrefsFile))
                {
                    string line = raw.Trim();
                    if (line.StartsWith("theme=", StringComparison.OrdinalIgnoreCase))
                        isLight = line.EndsWith("light", StringComparison.OrdinalIgnoreCase);
                    else if (line.StartsWith("fx=", StringComparison.OrdinalIgnoreCase))
                        fx = line.EndsWith("1", StringComparison.OrdinalIgnoreCase) ||
                             line.EndsWith("true", StringComparison.OrdinalIgnoreCase);
                }
            }
        }
        catch { }
        return new UiPreferences(isLight, fx);
    }

    public static void SavePreferences(UiPreferences prefs)
    {
        try
        {
            Directory.CreateDirectory(PrefsDir);
            File.WriteAllLines(PrefsFile,
            [
                $"theme={(prefs.IsLightTheme ? "light" : "dark")}",
                $"fx={(prefs.FxEnabled ? "1" : "0")}"
            ]);
        }
        catch { }
    }

    public static bool CanAnimate(bool fxEnabled) => fxEnabled && SystemAllowsMotion;

    private static readonly CubicEase SnapEase = new() { EasingMode = EasingMode.EaseOut };
    private static readonly SpringEase CrispSpring = new(0.84, 15.0);
    private static readonly SpringEase PopSpring = new(0.62, 18.0);

    static CyberMotion()
    {
        SnapEase.Freeze();
        CrispSpring.Freeze();
        PopSpring.Freeze();
    }

    public static void AnimateSandevistanSweep(FrameworkElement sweepBand, TranslateTransform translate, double containerWidth, bool enabled)
    {
        if (!CanAnimate(enabled))
        {
            sweepBand.Opacity = 0;
            return;
        }

        double w = Math.Max(420, containerWidth);
        translate.BeginAnimation(TranslateTransform.XProperty, null);
        sweepBand.BeginAnimation(UIElement.OpacityProperty, null);

        var moveAnim = new DoubleAnimation(-w * 0.85, w * 1.15, TimeSpan.FromMilliseconds(340))
        {
            EasingFunction = SnapEase
        };

        var opacityAnim = new DoubleAnimationUsingKeyFrames();
        opacityAnim.KeyFrames.Add(new LinearDoubleKeyFrame(0.0, KeyTime.FromTimeSpan(TimeSpan.Zero)));
        opacityAnim.KeyFrames.Add(new LinearDoubleKeyFrame(0.92, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(95))));
        opacityAnim.KeyFrames.Add(new LinearDoubleKeyFrame(0.0, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(340))));

        translate.BeginAnimation(TranslateTransform.XProperty, moveAnim);
        sweepBand.BeginAnimation(UIElement.OpacityProperty, opacityAnim);
    }

    public static void AnimateGlitchTitle(FrameworkElement cyanGhost, TranslateTransform cyanTx,
                                          FrameworkElement crimsonGhost, TranslateTransform crimsonTx,
                                          TranslateTransform baseTx, bool enabled)
    {
        if (!CanAnimate(enabled))
        {
            cyanGhost.Opacity = 0;
            crimsonGhost.Opacity = 0;
            baseTx.X = 0;
            return;
        }

        var cOp = new DoubleAnimationUsingKeyFrames();
        cOp.KeyFrames.Add(new DiscreteDoubleKeyFrame(0.95, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(0))));
        cOp.KeyFrames.Add(new DiscreteDoubleKeyFrame(0.85, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(75))));
        cOp.KeyFrames.Add(new DiscreteDoubleKeyFrame(0.65, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(170))));
        cOp.KeyFrames.Add(new LinearDoubleKeyFrame(0.0, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(300))));

        var cMove = new DoubleAnimationUsingKeyFrames();
        cMove.KeyFrames.Add(new DiscreteDoubleKeyFrame(-3.5, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(0))));
        cMove.KeyFrames.Add(new DiscreteDoubleKeyFrame(2.5, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(75))));
        cMove.KeyFrames.Add(new DiscreteDoubleKeyFrame(-1.5, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(170))));
        cMove.KeyFrames.Add(new LinearDoubleKeyFrame(0.0, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(300))));

        var rOp = new DoubleAnimationUsingKeyFrames();
        rOp.KeyFrames.Add(new DiscreteDoubleKeyFrame(0.9, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(0))));
        rOp.KeyFrames.Add(new DiscreteDoubleKeyFrame(0.75, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(90))));
        rOp.KeyFrames.Add(new DiscreteDoubleKeyFrame(0.4, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(190))));
        rOp.KeyFrames.Add(new LinearDoubleKeyFrame(0.0, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(300))));

        var rMove = new DoubleAnimationUsingKeyFrames();
        rMove.KeyFrames.Add(new DiscreteDoubleKeyFrame(3.5, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(0))));
        rMove.KeyFrames.Add(new DiscreteDoubleKeyFrame(-2.0, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(90))));
        rMove.KeyFrames.Add(new DiscreteDoubleKeyFrame(1.0, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(190))));
        rMove.KeyFrames.Add(new LinearDoubleKeyFrame(0.0, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(300))));

        var bMove = new DoubleAnimationUsingKeyFrames();
        bMove.KeyFrames.Add(new DiscreteDoubleKeyFrame(-1.5, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(0))));
        bMove.KeyFrames.Add(new DiscreteDoubleKeyFrame(1.5, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(85))));
        bMove.KeyFrames.Add(new DiscreteDoubleKeyFrame(-0.5, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(165))));
        bMove.KeyFrames.Add(new LinearDoubleKeyFrame(0.0, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(260))));

        cyanGhost.BeginAnimation(UIElement.OpacityProperty, cOp);
        cyanTx.BeginAnimation(TranslateTransform.XProperty, cMove);
        crimsonGhost.BeginAnimation(UIElement.OpacityProperty, rOp);
        crimsonTx.BeginAnimation(TranslateTransform.XProperty, rMove);
        baseTx.BeginAnimation(TranslateTransform.XProperty, bMove);
    }

    public static void AnimatePanelReveal(FrameworkElement element, bool enabled, double fromY = 10.0, int durationMs = 260)
    {
        if (element.RenderTransform is not TranslateTransform tx)
        {
            tx = new TranslateTransform();
            element.RenderTransform = tx;
        }

        if (!CanAnimate(enabled))
        {
            element.BeginAnimation(UIElement.OpacityProperty, null);
            tx.BeginAnimation(TranslateTransform.YProperty, null);
            element.Opacity = 1.0;
            tx.Y = 0.0;
            return;
        }

        element.BeginAnimation(UIElement.OpacityProperty,
            new DoubleAnimation(0.0, 1.0, TimeSpan.FromMilliseconds(durationMs * 0.85)) { EasingFunction = SnapEase });

        tx.BeginAnimation(TranslateTransform.YProperty,
            new DoubleAnimation(fromY, 0.0, TimeSpan.FromMilliseconds(durationMs)) { EasingFunction = CrispSpring });
    }

    public static void AnimatePop(FrameworkElement element, bool enabled, double peakScale = 1.14, int durationMs = 190)
    {
        if (!CanAnimate(enabled)) return;

        if (element.RenderTransform is not ScaleTransform st)
        {
            element.RenderTransformOrigin = new Point(0.5, 0.5);
            st = new ScaleTransform(1.0, 1.0);
            element.RenderTransform = st;
        }

        var anim = new DoubleAnimation(peakScale, 1.0, TimeSpan.FromMilliseconds(durationMs))
        {
            EasingFunction = PopSpring
        };
        st.BeginAnimation(ScaleTransform.ScaleXProperty, anim);
        st.BeginAnimation(ScaleTransform.ScaleYProperty, anim);
    }

    public static void AnimateRotate(RotateTransform transform, double toAngle, bool enabled, int durationMs = 200)
    {
        if (!CanAnimate(enabled))
        {
            transform.BeginAnimation(RotateTransform.AngleProperty, null);
            transform.Angle = toAngle;
            return;
        }

        transform.BeginAnimation(RotateTransform.AngleProperty,
            new DoubleAnimation(toAngle, TimeSpan.FromMilliseconds(durationMs)) { EasingFunction = CrispSpring });
    }

    public static void StartGridDrift(TranslateTransform gridTx, bool enabled)
    {
        if (!CanAnimate(enabled))
        {
            gridTx.BeginAnimation(TranslateTransform.XProperty, null);
            gridTx.BeginAnimation(TranslateTransform.YProperty, null);
            gridTx.X = 0;
            gridTx.Y = 0;
            return;
        }

        var loop = new DoubleAnimation(0, 28, TimeSpan.FromSeconds(14))
        {
            RepeatBehavior = RepeatBehavior.Forever
        };
        gridTx.BeginAnimation(TranslateTransform.XProperty, loop);
        gridTx.BeginAnimation(TranslateTransform.YProperty, loop);
    }

    public static void StopGridDrift(TranslateTransform gridTx)
    {
        gridTx.BeginAnimation(TranslateTransform.XProperty, null);
        gridTx.BeginAnimation(TranslateTransform.YProperty, null);
    }
}
