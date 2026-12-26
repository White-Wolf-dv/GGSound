using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using Brush = System.Windows.Media.Brush;
using Pen = System.Windows.Media.Pen;
using Point = System.Windows.Point;
using Size = System.Windows.Size;

namespace LanAudioStream;

/// <summary>
/// GPU-clean 45-degree chamfered polygon container inspired by Cyberpunk: Edgerunners HUD panels.
/// Renders crisp razor-sharp cut corners at any dynamic width/height with optional reticle ticks.
/// </summary>
public class ChamferBorder : Decorator
{
    public static readonly DependencyProperty BackgroundProperty =
        DependencyProperty.Register(nameof(Background), typeof(Brush), typeof(ChamferBorder),
            new FrameworkPropertyMetadata(null, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty BorderBrushProperty =
        DependencyProperty.Register(nameof(BorderBrush), typeof(Brush), typeof(ChamferBorder),
            new FrameworkPropertyMetadata(null, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty BorderThicknessProperty =
        DependencyProperty.Register(nameof(BorderThickness), typeof(double), typeof(ChamferBorder),
            new FrameworkPropertyMetadata(1.0, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty CutSizeProperty =
        DependencyProperty.Register(nameof(CutSize), typeof(double), typeof(ChamferBorder),
            new FrameworkPropertyMetadata(10.0, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty CutTopLeftProperty =
        DependencyProperty.Register(nameof(CutTopLeft), typeof(bool), typeof(ChamferBorder),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty CutTopRightProperty =
        DependencyProperty.Register(nameof(CutTopRight), typeof(bool), typeof(ChamferBorder),
            new FrameworkPropertyMetadata(true, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty CutBottomLeftProperty =
        DependencyProperty.Register(nameof(CutBottomLeft), typeof(bool), typeof(ChamferBorder),
            new FrameworkPropertyMetadata(true, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty CutBottomRightProperty =
        DependencyProperty.Register(nameof(CutBottomRight), typeof(bool), typeof(ChamferBorder),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty PaddingProperty =
        DependencyProperty.Register(nameof(Padding), typeof(Thickness), typeof(ChamferBorder),
            new FrameworkPropertyMetadata(new Thickness(0), FrameworkPropertyMetadataOptions.AffectsMeasure));

    public static readonly DependencyProperty AccentBrushProperty =
        DependencyProperty.Register(nameof(AccentBrush), typeof(Brush), typeof(ChamferBorder),
            new FrameworkPropertyMetadata(null, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty ShowReticlesProperty =
        DependencyProperty.Register(nameof(ShowReticles), typeof(bool), typeof(ChamferBorder),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty ClipChildToChamferProperty =
        DependencyProperty.Register(nameof(ClipChildToChamfer), typeof(bool), typeof(ChamferBorder),
            new FrameworkPropertyMetadata(false, FrameworkPropertyMetadataOptions.AffectsArrange));

    public Brush? Background { get => (Brush?)GetValue(BackgroundProperty); set => SetValue(BackgroundProperty, value); }
    public Brush? BorderBrush { get => (Brush?)GetValue(BorderBrushProperty); set => SetValue(BorderBrushProperty, value); }
    public double BorderThickness { get => (double)GetValue(BorderThicknessProperty); set => SetValue(BorderThicknessProperty, value); }
    public double CutSize { get => (double)GetValue(CutSizeProperty); set => SetValue(CutSizeProperty, value); }
    public bool CutTopLeft { get => (bool)GetValue(CutTopLeftProperty); set => SetValue(CutTopLeftProperty, value); }
    public bool CutTopRight { get => (bool)GetValue(CutTopRightProperty); set => SetValue(CutTopRightProperty, value); }
    public bool CutBottomLeft { get => (bool)GetValue(CutBottomLeftProperty); set => SetValue(CutBottomLeftProperty, value); }
    public bool CutBottomRight { get => (bool)GetValue(CutBottomRightProperty); set => SetValue(CutBottomRightProperty, value); }
    public Thickness Padding { get => (Thickness)GetValue(PaddingProperty); set => SetValue(PaddingProperty, value); }
    public Brush? AccentBrush { get => (Brush?)GetValue(AccentBrushProperty); set => SetValue(AccentBrushProperty, value); }
    public bool ShowReticles { get => (bool)GetValue(ShowReticlesProperty); set => SetValue(ShowReticlesProperty, value); }
    public bool ClipChildToChamfer { get => (bool)GetValue(ClipChildToChamferProperty); set => SetValue(ClipChildToChamferProperty, value); }

    protected override Size MeasureOverride(Size constraint)
    {
        var pad = Padding;
        double padW = pad.Left + pad.Right;
        double padH = pad.Top + pad.Bottom;
        if (Child == null) return new Size(padW, padH);

        var innerConstraint = new Size(
            Math.Max(0, constraint.Width - padW),
            Math.Max(0, constraint.Height - padH));
        Child.Measure(innerConstraint);
        return new Size(Child.DesiredSize.Width + padW, Child.DesiredSize.Height + padH);
    }

    protected override Size ArrangeOverride(Size arrangeSize)
    {
        if (Child != null)
        {
            var pad = Padding;
            var rect = new Rect(
                pad.Left,
                pad.Top,
                Math.Max(0, arrangeSize.Width - pad.Left - pad.Right),
                Math.Max(0, arrangeSize.Height - pad.Top - pad.Bottom));
            Child.Arrange(rect);

            if (ClipChildToChamfer && arrangeSize.Width > 0 && arrangeSize.Height > 0)
            {
                var geo = BuildPolygon(arrangeSize.Width, arrangeSize.Height, BorderThickness * 0.5);
                Child.Clip = new PathGeometry
                {
                    Figures = geo.Figures,
                    Transform = new TranslateTransform(-pad.Left, -pad.Top)
                };
            }
            else if (Child.Clip != null)
            {
                Child.Clip = null;
            }
        }
        return arrangeSize;
    }

    private PathGeometry BuildPolygon(double w, double h, double inset)
    {
        double left = inset;
        double top = inset;
        double right = Math.Max(left + 1, w - inset);
        double bottom = Math.Max(top + 1, h - inset);
        double maxCut = Math.Min((right - left) * 0.45, (bottom - top) * 0.45);
        double c = Math.Clamp(CutSize, 0, maxCut);

        var fig = new PathFigure { IsClosed = true, IsFilled = true };
        fig.StartPoint = new Point(CutTopLeft ? left + c : left, top);

        if (CutTopRight)
        {
            fig.Segments.Add(new LineSegment(new Point(right - c, top), true));
            fig.Segments.Add(new LineSegment(new Point(right, top + c), true));
        }
        else
        {
            fig.Segments.Add(new LineSegment(new Point(right, top), true));
        }

        if (CutBottomRight)
        {
            fig.Segments.Add(new LineSegment(new Point(right, bottom - c), true));
            fig.Segments.Add(new LineSegment(new Point(right - c, bottom), true));
        }
        else
        {
            fig.Segments.Add(new LineSegment(new Point(right, bottom), true));
        }

        if (CutBottomLeft)
        {
            fig.Segments.Add(new LineSegment(new Point(left + c, bottom), true));
            fig.Segments.Add(new LineSegment(new Point(left, bottom - c), true));
        }
        else
        {
            fig.Segments.Add(new LineSegment(new Point(left, bottom), true));
        }

        if (CutTopLeft)
        {
            fig.Segments.Add(new LineSegment(new Point(left, top + c), true));
        }

        var geo = new PathGeometry();
        geo.Figures.Add(fig);
        return geo;
    }

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth;
        double h = ActualHeight;
        if (w <= 1 || h <= 1) return;

        double thickness = Math.Max(0, BorderThickness);
        var geo = BuildPolygon(w, h, thickness * 0.5);
        Pen? pen = (BorderBrush != null && thickness > 0)
            ? new Pen(BorderBrush, thickness) { LineJoin = PenLineJoin.Miter }
            : null;
        pen?.Freeze();

        dc.DrawGeometry(Background, pen, geo);

        if (ShowReticles && AccentBrush != null)
        {
            var rPen = new Pen(AccentBrush, 1.5);
            rPen.Freeze();
            double tick = Math.Min(10, Math.Min(w, h) * 0.25);

            // Top-left reticle bracket
            if (!CutTopLeft)
            {
                dc.DrawLine(rPen, new Point(0.75, 0.75), new Point(tick, 0.75));
                dc.DrawLine(rPen, new Point(0.75, 0.75), new Point(0.75, tick));
            }
            // Bottom-right reticle bracket
            if (!CutBottomRight)
            {
                dc.DrawLine(rPen, new Point(w - tick, h - 0.75), new Point(w - 0.75, h - 0.75));
                dc.DrawLine(rPen, new Point(w - 0.75, h - tick), new Point(w - 0.75, h - 0.75));
            }
        }
    }
}
