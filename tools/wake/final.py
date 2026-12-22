import pickle,numpy as np,struct,glob,wave,json,shutil,os
from oww import *
mu,sd,W,Bs=pickle.load(open('head.pkl','rb'))
def score(F):
    if len(F)<16: return -20.
    a=(np.stack([F[i:i+16].ravel() for i in range(len(F)-15)])-mu)/sd
    for i in range(3): a=a@W[i]+Bs[i]; a=np.maximum(a,0) if i<2 else a
    s=a.ravel(); return np.convolve(s,[.5,.5],'valid').max() if len(s)>1 else s.max()
D=pickle.load(open('D.pkl','rb')); bank=pickle.load(open('bank.pkl','rb'))
sn=np.array([score(feats(noisy(x,15))) for d in D.values() for x in d['neg']]+[score(feats(noisy(x,15))) for x in bank]); mins=(sum(len(x) for d in D.values() for x in d['neg'])+sum(map(len,bank)))/960000
sc={l:np.array([score(feats(noisy(x,12))) for k,d in D.items() if k[0]==l for x in d['cmd']]) for l in('kk','en')}
real=[]
for f in glob.glob('sherpa-onnx-kws*/test_wavs/*.wav'):
    w=wave.open(f); x=np.frombuffer(w.readframes(w.getnframes()),'i2')/32768; real.append((os.path.basename(f),len(x)/16000,round(float(score(feats(noisy(x.astype('f'),None)))),1)))
for th in(1,2,3,4): print(th,{l:(v>th).mean().round(3) for l,v in sc.items()},'xato',(sn>th).sum(),'/',len(sn),'%.1f daq'%mins)
print('haqiqiy nutq',real)
A='/home/claude/repo/app/src/main/assets/voice'; os.makedirs(A,exist_ok=True)
b=struct.pack('<3i',0x314B574A,1536,3)+mu.astype('<f4').tobytes()+(1/sd).astype('<f4').tobytes()
for w,c in zip(W,Bs): b+=struct.pack('<2i',*w.shape)+w.astype('<f4').tobytes()+c.astype('<f4').tobytes()
open(A+'/wake.bin','wb').write(b)
shutil.copy('oww/melspectrogram.onnx',A+'/mel.onnx'); shutil.copy('oww/embedding_model.onnx',A+'/embed.onnx'); shutil.copy('spk8.onnx',A+'/speaker.onnx')
# Kotlin bilan solishtirish uchun namunalar
x=np.array([((i*37)%101-50)/25 for i in range(1536)],'f'); a=(x-mu)/sd
for i in range(3): a=a@W[i]+Bs[i]; a=np.maximum(a,0) if i<2 else a
print('head',float(a[0]))
from spk import fbank
n=np.arange(8000); s=np.trunc(8000*np.sin(.05*n)+3000*np.sin(.31*n+1)+((n*7919)%401-200)); f=fbank(s/32768); f=f-f.mean(0); print('fbank',f.shape,[round(float(f[i,j]),3) for i,j in((0,0),(10,5),(20,40),(30,79),(47,20))])
