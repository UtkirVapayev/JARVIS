# ovoz izi: ro'yxatdan o'tish (8x "Jarvis" + 3 gap) va tekshirish (Jarvis+buyruq)
import pickle,numpy as np,onnxruntime as o,itertools
D=pickle.load(open('D.pkl','rb'))
so=o.SessionOptions(); so.intra_op_num_threads=1
rng=np.random.default_rng(2)
def fbank(x,n=80):
    # Kaldi: 25/10 ms, povey oynasi, preemph .97, DC olib tashlash, log-mel 20..7600(-400)
    x=x*32768.; N=1+(len(x)-400)//160; f=np.stack([x[i*160:i*160+400] for i in range(N)]).astype('f8')
    f-=f.mean(1,keepdims=True); f=np.concatenate([f[:,:1]*(1-.97),f[:,1:]-.97*f[:,:-1]],1); a=np.arange(400); f*=(.5-.5*np.cos(2*np.pi*a/399))**.85
    P=np.abs(np.fft.rfft(f,512))**2; mel=lambda h:1127*np.log(1+h/700); lo,hi=mel(20),mel(8000); c=lo+np.arange(n+2)*(hi-lo)/(n+1); m=mel(np.arange(256)*16000/512)
    W=np.maximum(0,np.minimum((m-c[:-2,None])/(c[1:-1]-c[:-2])[:,None],(c[2:,None]-m)/(c[2:]-c[1:-1])[:,None])); return np.log(np.maximum(P[:,:256]@W.T,1.1920929e-7)).astype('f')
class M:
    def __init__(s,f): s.s=o.InferenceSession(f,so,providers=['CPUExecutionProvider']); s.n=s.s.get_inputs()[0].name; print(f,[ (i.name,i.shape) for i in s.s.get_inputs()],s.s.get_modelmeta().custom_metadata_map)
    def __call__(s,x): f=fbank(x); f=f-f.mean(0); e=s.s.run(None,{s.n:f[None]})[0].ravel(); return e/np.linalg.norm(e)
def noisy(x,snr):
    n=rng.standard_normal(len(x)); n=np.convolve(n,[.3]*3,'same'); return (x+n*np.sqrt((x**2).mean()/10**(snr/10)/n.var())).astype('f')
def ev(m):
    E={};T={}
    for k,d in D.items():
        e=np.mean([m(noisy(np.concatenate(d['enr'][i:i+3]),20)) for i in(0,3)]+[m(noisy(x,20)) for x in d['neg'][:3]],0); E[k]=e/np.linalg.norm(e)
        T[k]=[m(noisy(x,s)) for x in d['cmd'] for s in(20,8)],[m(noisy(x,15)) for x in d['one']]
    for j,nm in((0,'Jarvis+buyruq'),(1,'faqat Jarvis')):
        g=np.array([E[k]@v for k in D for v in T[k][j]]); b=np.array([E[k]@v for k in D for q in D if q!=k and q[0]==k[0] for v in T[q][j]])
        th=np.sort(b)[-max(1,len(b)//100)]; print(nm,'egasi',np.quantile(g,[.01,.05,.5]).round(2),'begona',np.quantile(b,[.5,.95,.99]).round(2),'1%% begonada egasi otadi: %.3f (th %.2f)'%((g>th).mean(),th))
if __name__=='__main__':
    m=M('3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx'); ev(m)
    import os
    try:
        from onnxruntime.quantization import quantize_dynamic,QuantType
        quantize_dynamic('3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx','spk8.onnx',weight_type=QuantType.QUInt8); print(os.path.getsize('spk8.onnx')); ev(M('spk8.onnx'))
    except Exception as e: print('quant',repr(e)[:300])
