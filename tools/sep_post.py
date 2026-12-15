"""Feine Trennung nach eigenen Regeln, wo die KI (Demucs) nicht weiter zerlegt.

  drums.wav -> kick.wav (unter 150 Hz), cymbals.wav (über 5 kHz), snare.wav (dazwischen = Rest)
  other.wav -> tonal.wav (gleichbleibende Töne: Flächen, Akkorde) und noise.wav (kurze Anschläge, Rauschen, Effekte)
               per Harmonisch/Perkussiv-Trennung (Medianfilter über Zeit bzw. Frequenz im Spektrogramm).
Die Teile ergeben zusammen wieder genau das Original (Differenz statt eigener Filter für den letzten Teil).
Aufruf: python sep_post.py <ordner mit drums.wav/other.wav>
"""
import sys, os
import numpy as np
from scipy.io import wavfile
from scipy.signal import butter, sosfiltfilt, stft, istft
from scipy.ndimage import median_filter


def read(p):
    sr, x = wavfile.read(p)
    x = x.astype(np.float32) / (32768.0 if x.dtype == np.int16 else 1.0)
    return sr, x if x.ndim == 2 else x[:, None]


def write(p, sr, x):
    wavfile.write(p, sr, np.clip(x * 32767, -32768, 32767).astype(np.int16))


def bands(x, sr):
    lo = sosfiltfilt(butter(4, 150, 'low', fs=sr, output='sos'), x, axis=0)
    hi = sosfiltfilt(butter(4, 5000, 'high', fs=sr, output='sos'), x, axis=0)
    return lo, x - lo - hi, hi


def hpss(x, sr, n=2048):
    tonal = np.zeros_like(x)
    for c in range(x.shape[1]):
        f, t, Z = stft(x[:, c], sr, nperseg=n, noverlap=n * 3 // 4)
        S = np.abs(Z)
        H = median_filter(S, size=(1, 17))   # glatt über die Zeit = gehaltene Töne
        P = median_filter(S, size=(17, 1))   # glatt über die Frequenz = Anschläge/Rauschen
        mask = H ** 2 / (H ** 2 + P ** 2 + 1e-12)
        _, y = istft(Z * mask, sr, nperseg=n, noverlap=n * 3 // 4)
        y = y[:len(x)]
        tonal[:len(y), c] = y
    return tonal, x - tonal


def main(d):
    if os.path.exists(f'{d}/drums.wav'):
        sr, x = read(f'{d}/drums.wav')
        for name, part in zip(('kick', 'snare', 'cymbals'), bands(x, sr)):
            write(f'{d}/{name}.wav', sr, part)
        os.remove(f'{d}/drums.wav')
    if os.path.exists(f'{d}/other.wav'):
        sr, x = read(f'{d}/other.wav')
        tonal, noise = hpss(x, sr)
        write(f'{d}/tonal.wav', sr, tonal)
        write(f'{d}/noise.wav', sr, noise)
        os.remove(f'{d}/other.wav')


if __name__ == '__main__':
    main(sys.argv[1])
