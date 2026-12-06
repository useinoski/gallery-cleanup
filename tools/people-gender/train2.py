import numpy as np, json
from sklearn.linear_model import LogisticRegression
sv=json.load(open('/tmp/gs/faces.json')); st=json.load(open('/tmp/gs/faces_train.json'))
Xv=np.load('/tmp/gs/Fv.npy'); Xt=np.load('/tmp/gs/Ft.npy')
yv=np.array([e['g']=='f' for e in sv]).astype(int); yt=np.array([e['g']=='f' for e in st]).astype(int)
cv=np.array([e['child'] for e in sv])
for C in [0.3,1,3,10,30]:
    m=LogisticRegression(C=C,max_iter=5000).fit(Xt,yt); p=m.predict_proba(Xv)[:,1]
    ok=(p>=0.5)==yv
    print(C,f"acc {ok.mean():.4f} adult {ok[~cv].mean():.4f} child {ok[cv].mean():.4f} women caught {(p>=0.5)[yv==1].mean():.4f} men caught {(p<0.5)[yv==0].mean():.4f}")
