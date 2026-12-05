import pandas as pd, json
FACE='/m/0dzct'; G={'/m/04yx4':'m','/m/01bl7v':'m','/m/03bt1vf':'f','/m/05r655':'f'}
parts=[c[c.LabelName.isin([FACE,*G])&(c.IsDepiction!=1)] for c in pd.read_csv('/tmp/g/train-bbox.csv',chunksize=2_000_000)]
d=pd.concat(parts); print(len(d))
faces=d[(d.LabelName==FACE)&(d.IsGroupOf!=1)]; ppl=d[d.LabelName.isin(G)&(d.IsGroupOf!=1)]
ids=set(faces.ImageID)&set(ppl.ImageID); print(len(ids))
faces=faces[faces.ImageID.isin(ids)&((faces.XMax-faces.XMin)>=0.10)]; ppl=ppl[ppl.ImageID.isin(ids)]
pg=dict(tuple(ppl.groupby('ImageID')))
out=[]
for fa in faces.itertuples():
    w=fa.XMax-fa.XMin; cx=(fa.XMin+fa.XMax)/2; cy=(fa.YMin+fa.YMax)/2; p=pg[fa.ImageID]
    inside=p[(p.XMin<=cx)&(p.XMax>=cx)&(p.YMin<=cy)&(p.YMax>=cy)&((p.XMax-p.XMin)>=w*0.9)&((p.XMax-p.XMin)<=w*6)]
    gs={G[l] for l in inside.LabelName}
    if len(gs)!=1: continue
    out.append(dict(id=fa.ImageID,split='train',g=gs.pop(),child=bool(inside.LabelName.isin(['/m/01bl7v','/m/05r655']).any()),box=[fa.XMin,fa.YMin,fa.XMax,fa.YMax],occ=int(fa.IsOccluded)))
print(len(out), sum(o['g']=='f' for o in out))
json.dump(out,open('/tmp/gs/faces_train_all.json','w'))
