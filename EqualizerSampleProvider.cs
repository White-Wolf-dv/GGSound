using NAudio.Wave;

namespace LanAudioStream;

public sealed class EqualizerSampleProvider : ISampleProvider
{
    public static readonly float[] BandFrequencies = [60f, 230f, 910f, 3600f, 14000f];
    private const float DefaultQ = 1.0f;

    private readonly ISampleProvider _source;
    private readonly int _channels;
    private readonly int _sampleRate;
    private readonly float[] _gainsDb;
    private readonly PeakingFilter[,] _filters;
    private volatile bool _isEnabled;
    private volatile bool _dirty;

    public WaveFormat WaveFormat => _source.WaveFormat;

    public bool IsEnabled
    {
        get => _isEnabled;
        set => _isEnabled = value;
    }

    public EqualizerSampleProvider(ISampleProvider source, float[] initialGainsDb, bool enabled)
    {
        _source = source;
        _channels = source.WaveFormat.Channels;
        _sampleRate = source.WaveFormat.SampleRate;
        _gainsDb = new float[BandFrequencies.Length];
        _filters = new PeakingFilter[_channels, BandFrequencies.Length];
        _isEnabled = enabled;

        for (int b = 0; b < BandFrequencies.Length; b++)
        {
            _gainsDb[b] = b < initialGainsDb.Length ? initialGainsDb[b] : 0f;
            for (int ch = 0; ch < _channels; ch++)
            {
                _filters[ch, b] = new PeakingFilter();
            }
        }

        UpdateCoefficients();
    }

    public void SetBandGain(int bandIndex, float gainDb)
    {
        if (bandIndex < 0 || bandIndex >= _gainsDb.Length) return;
        _gainsDb[bandIndex] = Math.Clamp(gainDb, -12f, 12f);
        _dirty = true;
    }

    public void SetAllGains(float[] gainsDb)
    {
        for (int i = 0; i < _gainsDb.Length && i < gainsDb.Length; i++)
        {
            _gainsDb[i] = Math.Clamp(gainsDb[i], -12f, 12f);
        }
        _dirty = true;
    }

    private void UpdateCoefficients()
    {
        float nyquist = _sampleRate * 0.48f;
        for (int b = 0; b < BandFrequencies.Length; b++)
        {
            float freq = Math.Min(BandFrequencies[b], nyquist);
            float gain = _gainsDb[b];
            for (int ch = 0; ch < _channels; ch++)
            {
                _filters[ch, b].Configure(_sampleRate, freq, DefaultQ, gain);
            }
        }
        _dirty = false;
    }

    public int Read(float[] buffer, int offset, int count)
    {
        int samplesRead = _source.Read(buffer, offset, count);
        if (samplesRead == 0) return 0;

        if (_dirty) UpdateCoefficients();
        if (!_isEnabled) return samplesRead;

        int bands = BandFrequencies.Length;
        for (int i = 0; i < samplesRead; i++)
        {
            int ch = i % _channels;
            float sample = buffer[offset + i];

            for (int b = 0; b < bands; b++)
            {
                sample = _filters[ch, b].Transform(sample);
            }

            if (sample > 1f) sample = MathF.Tanh(sample);
            else if (sample < -1f) sample = MathF.Tanh(sample);

            buffer[offset + i] = sample;
        }

        return samplesRead;
    }

    private sealed class PeakingFilter
    {
        private float _b0 = 1f, _b1, _b2, _a1, _a2;
        private float _z1, _z2;

        public void Configure(float sampleRate, float freq, float q, float gainDb)
        {
            if (MathF.Abs(gainDb) < 0.05f)
            {
                _b0 = 1f; _b1 = 0f; _b2 = 0f; _a1 = 0f; _a2 = 0f;
                return;
            }

            float a = MathF.Pow(10f, gainDb / 40f);
            float w0 = 2f * MathF.PI * freq / sampleRate;
            float cosW0 = MathF.Cos(w0);
            float sinW0 = MathF.Sin(w0);
            float alpha = sinW0 / (2f * q);

            float b0 = 1f + alpha * a;
            float b1 = -2f * cosW0;
            float b2 = 1f - alpha * a;
            float a0 = 1f + alpha / a;
            float a1 = -2f * cosW0;
            float a2 = 1f - alpha / a;

            float invA0 = 1f / a0;
            _b0 = b0 * invA0;
            _b1 = b1 * invA0;
            _b2 = b2 * invA0;
            _a1 = a1 * invA0;
            _a2 = a2 * invA0;
        }

        public float Transform(float input)
        {
            float output = _b0 * input + _z1;
            _z1 = _b1 * input - _a1 * output + _z2;
            _z2 = _b2 * input - _a2 * output;
            return output;
        }
    }
}
