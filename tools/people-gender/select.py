import pandas as pd, json, numpy as np, sys
FACE='/m/0dzct'; G={'/m/04yx4':'m','/m/01bl7v':'m','/m/03bt1vf':'f','/m/05r655':'f'}
out=[]
for split,f in [('validation','/tmp/g/validation-bbox.csv'),('test','/tmp/g/test-bbox.csv')]:
    d=pd.read_csv(f); d=d[d.LabelName.isin([FACE,*G])]
    d=d[(d.IsDepiction!=1)]
    for iid,g in d.groupby('ImageID'):
        faces=g[(g.LabelName==FACE)&(g.IsGroupOf!=1)]
        ppl=g[g.LabelName.isin(G)&(g.IsGroupOf!=1)]
        if len(faces)==0 or len(ppl)==0: continue
        for _,fa in faces.iterrows():
            w=fa.XMax-fa.XMin
            if w<0.10: continue
            cx=(fa.XMin+fa.XMax)/2; cy=(fa.YMin+fa.YMax)/2
            inside=ppl[(ppl.XMin<=cx)&(ppl.XMax>=cx)&(ppl.YMin<=cy)&(ppl.YMax>=cy)&((ppl.XMax-ppl.XMin)>=w*0.9)&((ppl.XMax-ppl.XMin)<=w*6)]
            gs={G[l] for l in inside.LabelName}
            if len(gs)!=1: continue
            child=any(l in('/m/01bl7v','/m/05r655') for l in inside.LabelName)
            out.append(dict(id=iid,split=split,g=gs.pop(),child=child,box=[fa.XMin,fa.YMin,fa.XMax,fa.YMax],occ=int(fa.IsOccluded)))
print(len(out), sum(o['g']=='f' for o in out), len({o['id'] for o in out}))
json.dump(out,open('/tmp/gs/faces.json','w'))
