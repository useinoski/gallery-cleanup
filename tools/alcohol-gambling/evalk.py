import numpy as np, json, sys
from sklearn.linear_model import LogisticRegression
from sklearn.model_selection import StratifiedKFold
from sklearn.preprocessing import StandardScaler
sel = json.load(open('/tmp/work/selection.json')); n=len(sel); ns=900
F = np.load(sys.argv[1]); X=F[:n+ns]; U=F[n+ns:]
names=['whisky','lineup','window','shop','coffee_mug','dark_bottle','espresso']
g = np.array([e['group'] for e in sel]+['synthetic']*ns)
lab=[set(e['labels']) for e in sel]+[set()]*ns
people=np.array([bool(l & {'Person','Human face','Selfie','Smile','Woman','Man','Girl','Boy','Child','Face','Portrait'}) for l in lab])
sc = StandardScaler().fit(X); Xs=sc.transform(X); Us=sc.transform(U)
w = np.where(np.isin(g,['hard2','synthetic']),3.0,1.0)
for task in ['alcohol','gambling']:
  y=(g==task).astype(int)
  for C in [float(c) for c in sys.argv[2].split(',')]:
    oof=np.zeros(len(y))
    for tr,te in StratifiedKFold(5,shuffle=True,random_state=3).split(Xs,g):
        oof[te]=LogisticRegression(C=C,max_iter=5000,class_weight='balanced').fit(Xs[tr],y[tr],sample_weight=w[tr]).predict_proba(Xs[te])[:,1]
    m=LogisticRegression(C=C,max_iter=5000,class_weight='balanced').fit(Xs,y,sample_weight=w)
    u=m.predict_proba(Us)[:,1]
    print(sys.argv[1].split('/')[-1], task, 'C',C, ' '.join(f'{a}={b:.3f}' for a,b in zip(names,u)))
    # recall at fixed look-alike FA
    for fa in [0.01,0.005,0.0025]:
        t=float(np.quantile(oof[g=='hard2'],1-fa))
        print(f'   hard2FA={fa}: t={t:.3f} recall={(oof[y==1]>=t).mean():.3f} random={(oof[g=="random"]>=t).mean():.4f} people={(oof[(y==0)&people]>=t).mean():.4f}')
  if len(sys.argv)>3: break
