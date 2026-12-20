#!/usr/bin/env python3
"""Synthetic 1090 MHz recording (2.4 MS/s, uint8 IQ) with aircraft at known positions.
make_iq.py out.uc8 seconds  -> also writes out.uc8.json with the true final state."""
import json, math, sys
import numpy as np
FS = 2.4e6
# icao, callsign, lat, lon, alt ft, gs kt, track deg, vrate fpm, amplitude
PLANES = [
 (0x4CA7B1, "DEMO101", 45.52, 12.10, 36000, 450, 115, 0, 50),
 (0x3C66A2, "DEMO202", 45.80, 12.55, 11000, 290, 225, -1800, 70),
 (0x4B1902, "DEMO303", 45.28, 11.75, 24000, 400, 20, 1500, 35),
 (0x300123, "DEMO404", 45.60, 12.28, 2500, 150, 40, 700, 90),
 (0x406B90, "DEMO505", 46.05, 11.95, 39000, 470, 165, 0, 22),
 (0x471F55, "DEMO606", 45.40, 12.75, 5500, 210, 290, -900, 60),
 (0x4400E3, "DEMO707", 45.10, 12.45, 31000, 430, 340, 0, 28),
]
def crc(bits):
    b = list(bits) + [0]*24
    G = [int(c) for c in f"{0x1FFF409:025b}"]
    for i in range(len(bits)):
        if b[i]:
            for j in range(25): b[i+j] ^= G[j]
    return b[-24:]
def bits(v, n): return [(v >> (n-1-i)) & 1 for i in range(n)]
def es(icao, me): m = bits(17,5)+bits(5,3)+bits(icao,24)+me; return m+crc(m)
def df11(icao): m = bits(11,5)+bits(5,3)+bits(icao,24); return m+crc(m)
def ident(cs):
    A = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ##### ###############0123456789######"
    me = bits(4,5)+bits(3,3)
    for c in cs.ljust(8): me += bits(A.index(c),6)
    return me
def NL(lat):
    if abs(lat) >= 87: return 1
    return int(2*math.pi/math.acos(1-(1-math.cos(math.pi/30))/math.cos(math.radians(lat))**2))
def pos(lat, lon, alt, odd):
    dlat = 360/(60-odd)
    yz = math.floor(2**17*((lat % dlat)/dlat)+.5)
    rlat = dlat*(yz/2**17+math.floor(lat/dlat))
    dlon = 360/max(NL(rlat)-odd,1)
    xz = math.floor(2**17*((lon % dlon)/dlon)+.5)
    n = int(round((alt+1000)/25))
    ac = bits(n>>4,7)+[1]+bits(n&15,4)
    return bits(11,5)+bits(0,3)+ac+[0,odd]+bits(yz%2**17,17)+bits(xz%2**17,17)
def vel(gs, trk, vr):
    e, n = gs*math.sin(math.radians(trk)), gs*math.cos(math.radians(trk))
    f = lambda v: [int(v<0)]+bits(int(round(abs(v)))+1,10)
    return bits(19,5)+bits(1,3)+[0,0]+bits(0,3)+f(e)+f(n)+[0]+[int(vr<0)]+bits(int(round(abs(vr)/64))+1,9)+[0,0]+[0]+bits(0,7)
def wave(msg, frac):
    """message envelope averaged over each sample, starting `frac` samples into the first one"""
    half = [1,0,1,0,0,0,0,1,0,1,0,0,0,0,0,0]
    for b in msg: half += [1,0] if b else [0,1]
    c = np.concatenate([[0], np.cumsum(half)])/2.0      # integral, in us
    n = int(len(half)*.5*2.4)+2
    edges = (np.arange(n+1)-frac)/2.4/0.5
    return np.diff(np.interp(edges, np.arange(len(c)), c))*2.4
def main(out, secs):
    rng = np.random.default_rng(1090)
    ev = []
    for p in PLANES:
        for rate, kind in ((2,'p'),(2,'v'),(.4,'i'),(1,'a')):
            t = rng.uniform(0,1/rate); k = 0
            while t < secs-.01: ev.append((t,kind,k,p)); t += 1/rate+rng.uniform(-.05,.05); k += 1
    ev.sort(key=lambda e: e[0]); n = int(secs*FS)
    def state(p,t):
        d = p[5]*1852/3600*t; r = math.radians(p[6])
        return p[2]+d*math.cos(r)/111195, p[3]+d*math.sin(r)/(111195*math.cos(math.radians(p[2]))), p[4]+p[7]*t/60
    i = 0; B = int(FS)
    with open(out,'wb') as f:
        tail = np.zeros(400,complex)
        for s in range(0,n,B):
            m = min(B,n-s); x = np.zeros(m+400,complex); x[:400] = tail
            while i < len(ev) and ev[i][0]*FS < s+m:
                t,kind,k,p = ev[i]; i += 1; la,lo,al = state(p,t)
                msg = df11(p[0]) if kind=='a' else es(p[0], pos(la,lo,al,k%2) if kind=='p' else vel(*p[5:8]) if kind=='v' else ident(p[1]))
                o = t*FS-s; w = wave(msg,o%1)
                ph = rng.uniform(0,6.28)+np.arange(len(w))*rng.uniform(-.05,.05)
                x[int(o):int(o)+len(w)] += p[8]*w*np.exp(1j*ph)
            tail = x[m:].copy(); x = x[:m]+(rng.normal(0,2.2,m)+1j*rng.normal(0,2.2,m))
            iq = np.empty(2*m); iq[::2] = x.real; iq[1::2] = x.imag
            f.write(np.clip(np.round(iq+127.5),0,255).astype(np.uint8).tobytes())
    json.dump({'messages':len(ev),'aircraft':{f'{p[0]:06X}':dict(zip(('lat','lon','alt'),state(p,secs)),callsign=p[1],gs=p[5],track=p[6],vrate=p[7]) for p in PLANES}},open(out+'.json','w'))
main(sys.argv[1], float(sys.argv[2]))
