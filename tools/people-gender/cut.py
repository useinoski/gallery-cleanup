import numpy as np, json
from sklearn.linear_model import LogisticRegression
sv=json.load(open('/tmp/gs/faces.json')); st=json.load(open('/tmp/gs/faces_train.json'))
Ft=np.load('/tmp/gs/Ft.npy'); Fv=np.load('/tmp/gs/Fv.npy')
yt=np.array([e['g']=='f' for e in st]); yv=np.array([e['g']=='f' for e in sv])
p=LogisticRegression(C=0.3,max_iter=5000).fit(Ft,yt).predict_proba(Fv)[:,1]
for t in [0.5,0.6,0.7,0.75,0.8,0.85,0.9]:
    W=p>=t; M=(1-p)>=t
    print(t,f"Women list: {W[yv].mean():.3f} of women, men in list {(~yv&W).sum()/W.sum():.3f} | Men list: {M[~yv].mean():.3f} of men, women in list {(yv&M).sum()/M.sum():.3f}")
