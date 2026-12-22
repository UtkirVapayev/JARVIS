import onnxruntime as o, numpy as np
so=o.SessionOptions(); so.intra_op_num_threads=1
S=lambda f:o.InferenceSession('oww/'+f,so,providers=['CPUExecutionProvider'])
mel,emb,hj=S('melspectrogram.onnx'),S('embedding_model.onnx'),S('hey_jarvis_v0.1.onnx')
rng=np.random.default_rng(0)
def noisy(x,snr=15,pre=24000,post=12000):
    x=np.concatenate([np.zeros(pre,'f'),x,np.zeros(post,'f')])
    if snr is None: return x
    n=rng.standard_normal(len(x)); n=np.convolve(n,[.3]*3,'same')
    p=(x**2).sum()/max(1,(np.abs(x)>1e-3).sum()); return (x+n*np.sqrt(p/10**(snr/10)/n.var())).astype('f')
def feats(x):
    m=mel.run(None,{mel.get_inputs()[0].name:(x*32767)[None].astype('f')})[0].squeeze()/10+2
    w=np.stack([m[i:i+76] for i in range(0,len(m)-75,8)])[...,None].astype('f')
    return emb.run(None,{emb.get_inputs()[0].name:w})[0].reshape(len(w),96)
def hey(f):
    r=[hj.run(None,{hj.get_inputs()[0].name:f[i:i+16][None]})[0].item() for i in range(len(f)-15)]; return max(r) if r else 0
if __name__=='__main__':
    W=np.load('W.npy',allow_pickle=True); N=np.load('N.npy',allow_pickle=True)
    print([ (i.name,i.shape) for s in(mel,emb,hj) for i in s.get_inputs()])
    fw=[feats(noisy(w[3])) for w in W]; fn=[feats(noisy(w[3])) for w in N]
    import pickle; pickle.dump((fw,fn),open('F.pkl','wb'))
    sw=np.array([hey(f) for f in fw]); sn=np.array([hey(f) for f in fn])
    for th in(.1,.3,.5):
        for l in('en','kk'):
            for h in(0,1):
                g=[s>th for s,w in zip(sw,W) if w[0]==l and (('Hey' in w[2] or 'Хей' in w[2])==bool(h))]; print(th,l,'hey' if h else 'jarvis',round(np.mean(g),2),len(g),end=' | ')
        print('FA',(sn>th).sum())
