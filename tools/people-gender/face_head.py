import numpy as np, json
from sklearn.linear_model import LogisticRegression
neg=json.load(open('/tmp/gs/neg.json')); Fn=np.load('/tmp/gs/Fn.npy')
Ft=np.load('/tmp/gs/Ft.npy'); Fv=np.load('/tmp/gs/Fv.npy')
sv=json.load(open('/tmp/gs/faces.json')); st=json.load(open('/tmp/gs/faces_train.json'))
kinds=np.array([e['kind'] for e in neg])
rng=np.random.RandomState(0); hold=np.array([hash(e['id'])%5==0 for e in neg])
# current gender head on non-faces
blob=np.fromfile('/tmp/gs/people_gender_head.bin','<f4'); w,b=blob[:512],blob[512]
pw=1/(1+np.exp(-(Fn@w+b)))
for k in ['flower','animal','thing','scene']: print('current head: woman>=0.5 on',k,round(float((pw[kinds==k]>=0.5).mean()),3))
X=np.concatenate([Ft,Fn[~hold]]); y=np.r_[np.ones(len(Ft)),np.zeros((~hold).sum())]
for C in [0.3,1,3]:
    m=LogisticRegression(C=C,max_iter=5000,class_weight='balanced').fit(X,y)
    pf=m.predict_proba(Fv)[:,1]; pn=m.predict_proba(Fn[hold])[:,1]
    for t in [0.5,0.8,0.9]:
        print(C,t,f"real faces kept {(pf>=t).mean():.4f}  non-faces passed {(pn>=t).mean():.4f}",{k:round(float((pn[kinds[hold]==k]>=t).mean()),3) for k in ['flower','animal','thing','scene']})
