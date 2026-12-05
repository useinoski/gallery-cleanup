import numpy as np, json, hashlib
from sklearn.linear_model import LogisticRegression
from sklearn.model_selection import StratifiedKFold
from sklearn.preprocessing import StandardScaler
sel=json.load(open('/tmp/work/selection.json')); n=len(sel); ns=900
F=np.load('/tmp/work/K_v2b2lite.npy'); P2=np.load('/tmp/v4/K_people2.npy')  # people2.json: 4,500 people photos, no drinks
X=np.concatenate([F[:n+ns],P2[:4500]]); U=np.concatenate([F[n+ns:],P2[4500:]])
g=np.array([e['group'] for e in sel]+['synthetic']*ns+['people2']*4500)
lab=[set(e['labels']) for e in sel]+[set()]*ns+[{'Person'}]*4500
people=np.array([bool(l & {'Person','Human face','Selfie','Smile','Woman','Man','Girl','Boy','Child','Face','Portrait'}) for l in lab])
w0=np.where(np.isin(g,['hard2','synthetic']),3.0,1.0)
sc=StandardScaler().fit(X); mu=sc.mean_; sd=sc.scale_
heads=[]; report={}
for task,t in [('alcohol',0.94),('gambling',0.94)]:
    # people2 only trains the alcohol head (weight 6): it cost the small gambling set recall.
    w=w0.copy(); w[g=='people2']=6.0 if task=='alcohol' else 0.0
    y=(g==task).astype(int); oof=np.zeros(len(y))
    for tr,te in StratifiedKFold(5,shuffle=True,random_state=3).split(X,g):
        s2=StandardScaler().fit(X[tr])
        oof[te]=LogisticRegression(C=0.01,max_iter=5000,class_weight='balanced').fit(s2.transform(X[tr]),y[tr],sample_weight=w[tr]).predict_proba(s2.transform(X[te]))[:,1]
    m=LogisticRegression(C=0.01,max_iter=5000,class_weight='balanced').fit(sc.transform(X),y,sample_weight=w)
    wr=m.coef_[0]/sd; br=m.intercept_[0]-np.sum(m.coef_[0]*mu/sd)
    heads.append((wr,br))
    r=dict(t=t, recall=round((oof[y==1]>=t).mean(),3), n_pos=int(y.sum()), lookalike=round((oof[g=='hard2']>=t).mean(),4), random=round((oof[g=='random']>=t).mean(),4), people=round((oof[(y==0)&people&(g!='people2')]>=t).mean(),4), people2=round((oof[g=='people2']>=t).mean(),4), hard=round((oof[g=='hard']>=t).mean(),4), synth=round((oof[g=='synthetic']>=t).mean(),4))
    if task=='alcohol':
        for sub in ['Cocktail','Beer','Wine','Whisky']:
            mk=np.array([sub in l for l in lab])&(y==1); r['recall_'+sub]=round((oof[mk]>=t).mean(),3)
    r['user']=[round(float(v),3) for v in 1/(1+np.exp(-(U@wr+br)))]
    report[task]=r; print(task, r)
arr=np.concatenate([heads[0][0],[heads[0][1]],heads[1][0],[heads[1][1]]]).astype('<f4'); arr.tofile('/tmp/models/alcohol_gambling_heads_v4.bin')
b=open('/tmp/models/alcohol_gambling_heads_v4.bin','rb').read(); print(len(b), hashlib.sha256(b).hexdigest())
a=arr.astype(np.float64); N=1408; s=lambda x:1/(1+np.exp(-x))
print('ref', s(a[N]), s(a[2*N+1]), s(a[:N].sum()*0.1+a[N]), s(a[N+1:2*N+1].sum()*0.1+a[2*N+1]))
json.dump(report, open('/tmp/work/report_v4.json','w'))
