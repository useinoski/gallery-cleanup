import numpy as np, json, hashlib
from sklearn.linear_model import LogisticRegression
from sklearn.model_selection import StratifiedKFold
sel = json.load(open('/tmp/work/selection.json')); n=len(sel); ns=900
F = np.load('/tmp/work/F_dev.npy'); X=F[:n+ns]; U=F[n+ns:]
g = np.array([e['group'] for e in sel]+['synthetic']*ns)
w = np.where(np.isin(g, ['hard2','synthetic']), 3.0, 1.0)
y = (g=='gambling').astype(int); oof=np.zeros(len(y))
for tr, te in StratifiedKFold(5, shuffle=True, random_state=3).split(X, g):
    oof[te] = LogisticRegression(C=0.03, max_iter=8000, class_weight='balanced').fit(X[tr], y[tr], sample_weight=w[tr]).predict_proba(X[te])[:,1]
for t in [0.9,0.95,0.97,0.98]:
    print('gambling', t, 'recall', round((oof[y==1]>=t).mean(),3), 'random', round((oof[g=='random']>=t).mean(),4), 'hard2', round((oof[g=='hard2']>=t).mean(),4), 'alcohol', round((oof[g=='alcohol']>=t).mean(),4))
m = LogisticRegression(C=0.03, max_iter=8000, class_weight='balanced').fit(X, y, sample_weight=w)
a = json.load(open('/tmp/work/alc3_0.03_3.0.json'))
arr = np.concatenate([a['w'], [a['b']], m.coef_[0], [m.intercept_[0]]]).astype('<f4'); arr.tofile('/tmp/models/alcohol_gambling_heads_v2.bin')
b=open('/tmp/models/alcohol_gambling_heads_v2.bin','rb').read(); print(len(b), hashlib.sha256(b).hexdigest())
a64=arr.astype(np.float64); N=1280; s=lambda x:1/(1+np.exp(-x))
print('ref', s(a64[N]), s(a64[2*N+1]), s(a64[:N].sum()+a64[N]), s(a64[N+1:2*N+1].sum()+a64[2*N+1]))
print('user', s(U@a64[:N]+a64[N]), s(U@a64[N+1:2*N+1]+a64[2*N+1]))
