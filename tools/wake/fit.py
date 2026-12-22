import numpy as np,pickle,time,sys
d=np.load('T.npz'); X,Y=d['X'],d['Y']; X=X.reshape(len(X),-1); mu,sd=X.mean(0),X.std(0)+1e-3; X=(X-mu)/sd
pf,nf=pickle.load(open('E.pkl','rb')); rng=np.random.default_rng(1)
H=[64,32]; sz=[X.shape[1]]+H+[1]
W=[rng.standard_normal((a,b)).astype('f')*np.sqrt(2/a) for a,b in zip(sz,sz[1:])]; Bs=[np.zeros(b,'f') for b in sz[1:]]
par=W+Bs; m=[np.zeros_like(p) for p in par]; v=[np.zeros_like(p) for p in par]
def fwd(x,tr=False):
    A=[x];Z=[]
    if tr: A[0]=x*(rng.random(x.shape,dtype='f')>.2)/.8
    for i in range(3):
        z=A[-1]@W[i]+Bs[i]; a=np.maximum(z,0) if i<2 else z
        if tr and i<2: a=a*(rng.random(a.shape,dtype='f')>.3)/.7*1
        A.append(a);Z.append(z)
    return A,Z
sig=lambda z:1/(1+np.exp(-np.clip(z,-30,30)))
def score(F): 
    if len(F)<16: return -20.
    w=np.stack([F[i:i+16].ravel() for i in range(len(F)-15)]); return fwd((w-mu)/sd)[0][-1].ravel()
def smooth(s): s=np.atleast_1d(s); return np.convolve(s,np.ones(2)/2,'valid').max() if len(s)>1 else s.max()
def ev():
    sp=np.array([smooth(score(f[2])) for f in pf]); sn=np.array([smooth(score(f[2])) for f in nf]); L=np.array([f[0] for f in pf]); hey=np.array([f[1]=='hey' for f in pf]); mins=sum(f[3] for f in nf)/60
    for th in(0,2,4,6): print('  th',th,{l:round(float((sp[L==l]>th).mean()),3) for l in('en','kk','tr','ru')},'xato',int((sn>th).sum()),'/',len(sn),'= %.1f/daq'%((sn>th).sum()/mins),[nf[i][1][:40] for i in np.argsort(-sn)[:3]] if th==4 else '',flush=True)
pi=np.nonzero(Y>0)[0]; ni=np.nonzero(Y==0)[0]; step=0; print(X.shape,len(pi),len(ni)); hard=ni
EP=int(sys.argv[1]) if len(sys.argv)>1 else 12
for ep in range(EP):
    lr=1e-3*(.5*(1+np.cos(np.pi*ep/EP))+.02)
    for _ in range(500):
        b=np.r_[rng.choice(pi,96),rng.choice(ni,192),rng.choice(hard,224)]; y=Y[b]; A,Z=fwd(X[b],True); p=sig(A[-1].ravel()); wt=np.where(y>0,2.,1.)/len(b); g=(wt*(p-y))[:,None].astype('f'); G=[0]*6
        for i in(2,1,0):
            G[i]=A[i].T@g+1e-4*W[i]; G[3+i]=g.sum(0)
            if i: g=(g@W[i].T)*(Z[i-1]>0)
        step+=1
        for j,(q,gr) in enumerate(zip(par,G)): m[j]=.9*m[j]+.1*gr; v[j]=.999*v[j]+.001*gr**2; q-=(lr*(m[j]/(1-.9**step))/(np.sqrt(v[j]/(1-.999**step))+1e-8)).astype('f')
    s=np.concatenate([fwd(X[i:i+20000])[0][-1].ravel() for i in range(0,len(X),20000)]); hn=ni[np.argsort(-s[ni])[:6000]]; hard=hn
    if ep%3==2 or ep==EP-1: print('ep',ep,'neg>0 train',int((s[ni]>0).sum()),'pos',(s[pi]>0).mean().round(3)); ev()
pickle.dump((mu,sd,W,Bs),open('head.pkl','wb'))
