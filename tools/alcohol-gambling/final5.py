# Heads v5 on TinyCLIP ViT-40M/32 (LAION-400M) embeddings from the exact
# LiteRT file the app ships (feats_clip.py). Same data and folds as final4.py.
import numpy as np, json, hashlib, sys
from sklearn.linear_model import LogisticRegression
from sklearn.model_selection import StratifiedKFold
from sklearn.preprocessing import StandardScaler
sel=json.load(open('/tmp/work/selection.json')); n=len(sel); ns=900
E=np.load('/tmp/clip/L40_all.npy')  # paths_k.txt (sel, synth, 7 user photos) + people2 paths
X=np.concatenate([E[:n+ns],E[n+ns+7:n+ns+7+4500]])
U=np.load('/tmp/clip/L40_user.npy'); upaths=[l.strip().split('/')[-1] for l in open('/tmp/clip/paths_user.txt')]
g=np.array([e['group'] for e in sel]+['synthetic']*ns+['people2']*4500)
lab=[set(e['labels']) for e in sel]+[set()]*ns+[{'Person'}]*4500
people=np.array([bool(l & {'Person','Human face','Selfie','Smile','Woman','Man','Girl','Boy','Child','Face','Portrait'}) for l in lab])
neg=(g!='alcohol')&(g!='gambling')
w0=np.where(np.isin(g,['hard2','synthetic']),3.0,1.0)
PW={'alcohol':6.0,'gambling':float(sys.argv[1]) if len(sys.argv)>1 else 1.0}
CUT={'alcohol':float(sys.argv[2]) if len(sys.argv)>2 else 0.98,'gambling':float(sys.argv[3]) if len(sys.argv)>3 else 0.98}
sc=StandardScaler().fit(X); mu=sc.mean_; sd=sc.scale_
heads=[]; report={}
for task in ['alcohol','gambling']:
    t=CUT[task]; w=w0.copy(); w[g=='people2']=PW[task]
    y=(g==task).astype(int); oof=np.zeros(len(y))
    for tr,te in StratifiedKFold(5,shuffle=True,random_state=3).split(X,g):
        s2=StandardScaler().fit(X[tr])
        oof[te]=LogisticRegression(C=0.01,max_iter=5000,class_weight='balanced').fit(s2.transform(X[tr]),y[tr],sample_weight=w[tr]).predict_proba(s2.transform(X[te]))[:,1]
    m=LogisticRegression(C=0.01,max_iter=5000,class_weight='balanced').fit(sc.transform(X),y,sample_weight=w)
    wr=m.coef_[0]/sd; br=m.intercept_[0]-np.sum(m.coef_[0]*mu/sd); heads.append((wr,br))
    r=dict(t=t, recall=round((oof[y==1]>=t).mean(),3), n_pos=int(y.sum()), all_neg=round((oof[neg]>=t).mean(),4), lookalike=round((oof[g=='hard2']>=t).mean(),4), random=round((oof[g=='random']>=t).mean(),4), people=round((oof[neg&people&(g!='people2')]>=t).mean(),4), people2=round((oof[g=='people2']>=t).mean(),4), synth=round((oof[g=='synthetic']>=t).mean(),4))
    if task=='alcohol':
        for sub in ['Cocktail','Beer','Wine','Whisky']:
            mk=np.array([sub in l for l in lab])&(y==1); r['recall_'+sub]=round((oof[mk]>=t).mean(),3)
    for c in [0.94,0.97,0.98,0.99]: r[f'at{c}']=(round((oof[y==1]>=c).mean(),3), round((oof[neg]>=c).mean(),4))
    r['user']={p[:14]:round(float(v),3) for p,v in zip(upaths,1/(1+np.exp(-(U@wr+br))))}
    report[task]=r; print(task, json.dumps(r))
arr=np.concatenate([heads[0][0],[heads[0][1]],heads[1][0],[heads[1][1]]]).astype('<f4'); arr.tofile('/tmp/models/alcohol_gambling_heads_v5.bin')
b=open('/tmp/models/alcohol_gambling_heads_v5.bin','rb').read(); print(len(b), hashlib.sha256(b).hexdigest())
a=arr.astype(np.float64); N=512; s=lambda x:1/(1+np.exp(-x))
print('ref', s(a[N]), s(a[2*N+1]), s(a[:N].sum()*0.1+a[N]), s(a[N+1:2*N+1].sum()*0.1+a[2*N+1]))
json.dump(report, open('/tmp/work/report_v5.json','w'))
