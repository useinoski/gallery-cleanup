import numpy as np, json, sys
from sklearn.linear_model import LogisticRegression
from sklearn.model_selection import StratifiedKFold
from sklearn.preprocessing import StandardScaler
sel=json.load(open('/tmp/work/selection.json')); n=len(sel); ns=900
g=np.array([e['group'] for e in sel]+['synthetic']*ns+['people2']*4500)
def feats(name):
    if name=='v4':
        F=np.load('/tmp/work/K_v2b2lite.npy'); P=np.load('/tmp/v4/K_people2.npy'); return np.concatenate([F[:n+ns],P[:4500]])
    E=np.load(f'/tmp/clip/E{name}_all.npy'); E=E/np.linalg.norm(E,axis=1,keepdims=True)
    return np.concatenate([E[:n+ns],E[n+ns+7:n+ns+7+4500]])
for name in sys.argv[2:]:
  X=feats(name)
  for task in ['alcohol','gambling']:
    y=(g==task).astype(int); neg=(g!='alcohol')&(g!='gambling')
    for C in [float(c) for c in sys.argv[1].split(',')]:
      w=np.where(np.isin(g,['hard2','synthetic']),3.0,1.0); w[g=='people2']=6.0 if task=='alcohol' else 0.0
      oof=np.zeros(len(y))
      for tr,te in StratifiedKFold(5,shuffle=True,random_state=3).split(X,g):
        s=StandardScaler().fit(X[tr]); oof[te]=LogisticRegression(C=C,max_iter=5000,class_weight='balanced').fit(s.transform(X[tr]),y[tr],sample_weight=w[tr]).predict_proba(s.transform(X[te]))[:,1]
      np.save(f'/tmp/clip/oof_{name}_{task}_{C}.npy',oof)
      r=[]
      for fa in [0.009,0.005,0.0025]:
        t=np.quantile(oof[neg],1-fa); r.append(f'FA{fa*100:.2f}%: t={t:.3f} recall={(oof[y==1]>=t).mean():.3f} people2={(oof[g=="people2"]>=t).mean():.4f} lookalike={(oof[g=="hard2"]>=t).mean():.4f}')
      print(name,task,'C',C,' | '.join(r),flush=True)
