#!/usr/bin/env python3
"""resample.py in_2.0MSPS.bin out_2.4MSPS.uc8 - FFT resampling of a uint8 IQ recording"""
import sys, numpy as np
d = np.fromfile(sys.argv[1], np.uint8).astype(float)-127.5; d = d[:len(d)//2*2]; x = d[::2]+1j*d[1::2]
x = x[:len(x)//5*5]; n, m = len(x), len(x)*6//5
X = np.fft.fft(x); Y = np.zeros(m, complex); h = n//2; Y[:h] = X[:h]; Y[-(n-h):] = X[h:]
y = np.fft.ifft(Y)*m/n; o = np.empty(2*m); o[::2] = y.real; o[1::2] = y.imag
np.clip(np.round(o+127.5),0,255).astype(np.uint8).tofile(sys.argv[2])
