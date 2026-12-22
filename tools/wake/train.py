import pickle,numpy as np,os,random,time
from oww import mel,emb
rng=np.random.default_rng(5); random.seed(5)
P=[];N=[]
for i in(0,1):
    p,n=pickle.load(open(f'g{i}.pkl','rb')); P+=p; N+=n
istest=lambda c:(c[0]=='en' and c[1]%10==0) or c[1] in('kk_KZ-issai-high4','kk_KZ-issai-high5','kk_KZ-raya-x_low0','tr_TR-dfki-medium0','ru_RU-dmitri-medium0')
def feats(x):
    m=mel.run(None,{mel.get_inputs()[0].name:(x*32767)[None].astype('f')})[0].squeeze()/10+2
    w=np.stack([m[i:i+76] for i in range(0,len(m)-75,8)])[...,None].astype('f'); return emb.run(None,{emb.get_inputs()[0].name:w})[0].reshape(len(w),96).astype('f')
def aug(x,snr=None):
    if rng.random()<.5:
        n=int(rng.uniform(800,5000)); h=rng.standard_normal(n)*np.exp(-np.arange(n)/(n/6)); h[0]=0; h*=rng.uniform(.1,.6)/np.sqrt((h**2).sum()); h[0]=1; L=len(x); F=2**int(np.ceil(np.log2(L+n))); x=np.fft.irfft(np.fft.rfft(x,F)*np.fft.rfft(h,F),F)[:L]
    s=rng.uniform(3,28) if snr is None else snr; n=rng.standard_normal(len(x)); 
    if rng.random()<.7: k=int(rng.integers(2,12)); n=np.convolve(n,np.ones(k)/k,'same')
    p=(x**2).sum()/max(1,(np.abs(x)>.01*np.abs(x).max()).sum()); x=x+n*np.sqrt(p/10**(s/10)/n.var())
    return x/np.abs(x).max()*10**rng.uniform(-1.6,-.05)
f=lambda c:c[3].astype('f8')/32768
def posclip(c,pool):
    pre=np.zeros(int(rng.uniform(1.6,2.4)*16000))
    if rng.random()<.35: t=f(random.choice(pool))[-20000:]*rng.uniform(.2,1); g=int(rng.uniform(1500,6000)); pre[-g-len(t):-g]=t[:len(pre)-g] if len(t)<=len(pre)-g else t[-(len(pre)-g):]
    j=f(c); post=np.zeros(16000)
    if rng.random()<.6: g=int(rng.uniform(0,4000)); t=f(random.choice(pool))[:16000-g]; post[g:g+len(t)]=t
    return aug(np.concatenate([pre,j,post])),len(pre)+len(j)-800
def build(test,rp,rn):
    pl=[c for c in P if istest(c)==test]; nl=[c for c in N if istest(c)==test]; X=[];Y=[];pf=[];nf=[]
    for c in pl:
        for _ in range(rp*(1 if c[0]=='en' else 2)):
            x,e=posclip(c,nl); F=feats(x); 
            if test: pf.append((c[0],'hey' if 'Hey' in c[2] else 'j',F)); continue
            i0=int(np.ceil((e-12160)/1280)) # i-embedding [i*1280,i*1280+12160]
            for d in range(0,4):
                k=i0+d
                if k-15>=0 and k<len(F): X.append(F[k-15:k+1]);Y.append(1)
    for c in nl:
        for _ in range(rn):
            x=aug(np.concatenate([np.zeros(24000),f(c),np.zeros(8000)])); F=feats(x)
            if test: nf.append((c[0],c[2],F,len(c[3])/16000)); continue
            for k in range(15+int(rng.integers(0,2)),len(F),2): X.append(F[k-15:k+1]);Y.append(0)
    return (pf,nf) if test else (np.array(X,'f'),np.array(Y,'f'))
if not os.path.exists('T.npz'):
    t=time.time(); X,Y=build(False,2,3); np.savez('T.npz',X=X,Y=Y); print('train',X.shape,Y.mean(),time.time()-t,flush=True)
    pickle.dump(build(True,2,1),open('E.pkl','wb')); print('test',time.time()-t,flush=True)
