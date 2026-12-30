"""Draws the sound of the NanOS intro (times from intro.js), placed in space for two speakers: every sound comes from where
its picture is, the somersault circles the listener. Same wooden mallet and D-A as NanSplit.
Run: python suara.py out.wav, then ffmpeg -i out.wav -ar 48000 -f s16le ../../assets/intro.pcm"""
import numpy as np,sys,wave
R=44100; N=int(R*6); dry=np.zeros((2,N)); wet=np.zeros((2,N)); rnd=np.random.default_rng(7)
def tt(d): return np.arange(int(d*R))/R
def low(x,f):                                              # gentle low-pass, without delay
    X=np.fft.rfft(x,2*len(x)); q=np.fft.rfftfreq(2*len(x),1/R); return np.fft.irfft(X/(1+(q/f)**2),2*len(x))[:len(x)]
def add(x,t,g,w=.15,az=0):
    """az: degrees, or (from, to). 0 ahead, -90 left, 90 right, 180 behind. The far ear hears it later, softer and duller."""
    x=np.concatenate([x*g,np.zeros(64)]); n=len(x); a=np.radians(np.linspace(*(az if isinstance(az,tuple) else (az,az)),n))
    side=np.sin(a); back=np.clip(-np.cos(a),0,1); k=np.arange(n); dull=low(x,1500); x=x*(1-.5*back)+low(x,2600)*.5*back
    i=int(t*R)
    for ear,s in ((0,-side),(1,side)):
        far=np.clip(-s,0,1); y=np.interp(k-far*.00062*R,k,x*(1-.75*far)+dull*.75*far)*np.sin((s*.92+1)*np.pi/4)*1.414
        m=min(n,N-i); dry[ear,i:i+m]+=y[:m]; wet[ear,i:i+m]+=y[:m]*w
        j=i+int((.011+.006*ear)*R); m=min(n,N-j); dry[1-ear,j:j+m]+=low(y,3000)[:m]*(.10+.16*back.max())   # the opposite wall
def env(t,a,d): return np.minimum(1,t/a)*np.exp(-t/d)
def mallet(f,t,g,d=.5,w=.5,az=0):
    x=tt(d*4); add((np.sin(2*np.pi*f*x)*env(x,.002,d)+.35*np.sin(2*np.pi*f*3.93*x)*env(x,.001,d*.16)+.12*np.sin(2*np.pi*f*9.2*x)*env(x,.001,.02)),t,g,w,az)
def tok(f,t,g,d=.03,az=0,w=.2):
    x=tt(.2); add(np.sin(2*np.pi*f*x*(1+.25*np.exp(-x/.006)))*env(x,.001,d),t,g,w,az)
def thump(t,g,a=170,b=62,d=.12,az=0,w=.12):
    x=tt(.6); f=b+(a-b)*np.exp(-x/.035); add(np.sin(2*np.pi*np.cumsum(f)/R)*env(x,.002,d),t,g,w,az)
def boom(t,g,f=55,d=.42):                                  # deep, with overtones that small TV speakers can play
    x=tt(1.8); p=2*np.pi*np.cumsum(f*(1+.9*np.exp(-x/.03)))/R; add(np.tanh(2.2*np.sin(p))*env(x,.003,d)+.5*np.sin(2*p)*env(x,.003,d*.6),t,g,.35)
def glide(a,b,t,d,g,az=0,w=.25):
    x=tt(d); f=a*(b/a)**(x/d); p=2*np.pi*np.cumsum(f)/R; add((np.sin(p)+.25*np.sin(2*p))*np.sin(np.pi*x/d)**.7,t,g,w,az)
def air(t,d,g,a,b,peak=.7,az=0,w=.4):
    x=tt(d); n=rnd.standard_normal(len(x)); y=np.zeros(len(x)); lo=bp=0.
    for i in range(len(x)):
        k=2*np.sin(np.pi*(a*(b/a)**(i/len(x)))/R); lo+=k*bp; bp+=k*(n[i]-lo-.9*bp); y[i]=bp
    u=x/d; add(y*np.where(u<peak,(u/peak)**1.6,((1-u)/(1-peak))**1.2),t,g,w,az)
def bloom(fs,t,d,g,w=.6):                                  # a chord spread from wall to wall
    x=tt(d); e=np.minimum(1,x/.12)*np.exp(-x/(d*.3))
    for i,f in enumerate(fs):
        for s,c in ((-1,1.004),(1,.996)): add(np.sin(2*np.pi*f*c*x+i)*e/len(fs),t,g*.9,w,s*(35+50*i/max(1,len(fs)-1)))
D3,A3,D4,FS4,A4,D5,A5,D6=146.83,220,293.66,369.99,440,587.33,880,1174.66
tok(D6,.05,.42,.045,w=.6); tok(D6,.26,.52,.05,w=.7)       # the standby light, far away in a dark room
for s in (-1,1): air(.40,.5,.34,250,1500,az=(0,s*110))     # the world opens past both ears
bloom([D3,A3,D4],.46,1.2,.34); boom(.48,.34,55,.32)
glide(170,440,.48,.17,.38)                                 # the remote stretches
for f,t,z in((560,.66,-25),(700,.74,0),(880,.80,25)): tok(f,t,.42,.04,az=z)
air(1.06,.22,.12,1800,500,.85,(-20,-70)); thump(1.28,.52,az=-60,w=.25); tok(230,1.28,.36,.05,-70)   # the left stem falls and lands
air(1.23,.22,.12,1800,500,.85,(20,70)); thump(1.45,.52,185,70,az=60,w=.25); tok(262,1.45,.36,.05,70)  # and the right one
tok(900,1.30,.10,.015,-15); tok(1050,1.47,.10,.015,15)     # the remote starts, twice
tok(1500,1.75,.06,.012)                                    # blink
glide(260,190,1.74,.15,.08)                                # it crouches, and somersaults around you
glide(300,980,1.90,.29,.15,(-30,-390),.35); air(1.90,.29,.26,500,2400,.5,(-30,-390))
boom(2.20,.42); thump(2.20,.34,190,73); mallet(D5,2.20,.34,.30,.6,-28)                    # it fits: D
boom(2.35,.30,73.4,.5); mallet(A5,2.35,.36,.60,.8,28); bloom([D4,FS4,A4,D5],2.23,2.0,.10,.8)  # A, and the room lights up
air(2.48,.38,.13,600,1900,.35,(0,85))                      # the name slides out to the right
tok(1500,2.90,.07,.012,-30)                                # blink
for s in (-1,1): air(3.25,.70,.48,220,2800,.84,(s*8,s*150))  # through the button: the world rushes past both ears
boom(3.84,.34,49,.5); mallet(D6,3.87,.12,.5,1,-50); mallet(A5,3.93,.07,.5,1,50)
# the hall: its own echo for each ear
m=int(R*1.5); q=np.arange(m)/R; n=2**20; out=np.zeros((2,N))
for ear in (0,1):
    ir=low(rnd.standard_normal(m),5200)*np.exp(-q/.34)*np.minimum(1,q/.012); ir/=np.sqrt((ir**2).sum())
    out[ear]=dry[ear]+.62*np.fft.irfft(np.fft.rfft(.75*wet[ear]+.25*wet[1-ear],n)*np.fft.rfft(ir,n),n)[:N]
# wider than the speakers stand, but the bass stays in the middle
mid,side=(out[0]+out[1])/2,(out[0]-out[1])/2; side=(side-low(side,180))*1.45; out=np.stack([mid+side,mid-side])
out[:,-R//2:]*=np.linspace(1,0,R//2); out/=np.abs(out).max()
# The mean of 50 ms blocks, quiet ones left out. A Spotify song measured -13.4 dB on the TV; that was a bit too loud here,
# and -22.6 too soft. Peaks stay under -1.5 dB.
LEVEL,TOP,B=-16.5,10**(-1.5/20),R//20
def level(x):
    p=(x[:,:N//B*B].reshape(2,-1,B)**2).mean((0,2))+1e-9; return 10*np.log10(p[p>p[p>1e-6].mean()/10].mean())
def limit(x):
    k=int(R*.004); a=np.pad(np.abs(x).max(0),k); peak=np.max(np.lib.stride_tricks.sliding_window_view(a,2*k+1),axis=1)
    g=np.pad(np.minimum(1,TOP/np.maximum(peak,1e-9)),k,mode='edge'); return x*np.convolve(g,np.ones(2*k+1)/(2*k+1),'valid')
gain=1.
for _ in range(12): gain*=10**((LEVEL-level(limit(out*gain)))/20)
out=limit(out*gain)
w=wave.open(sys.argv[1],'wb'); w.setnchannels(2); w.setsampwidth(2); w.setframerate(R); w.writeframes((out.T*32767).astype('<i2').tobytes())
