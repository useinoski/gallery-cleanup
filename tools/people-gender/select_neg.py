# Non-face crops for the "is this a real face" head: flowers, plants, animals,
# food, toys and random spots, from photos with no person boxed at all.
import pandas as pd, json, random
random.seed(7)
HUMAN={'/m/01g317','/m/0dzct','/m/04hgtk','/m/04yx4','/m/03bt1vf','/m/01bl7v','/m/05r655','/m/02p0tk3','/m/014sv8','/m/03q69','/m/0283dt1','/m/0k0pj','/m/09j2d','/m/01n5jq','/m/06msq'}
GROUPS={'flower':['/m/0c9ph5','/m/06m11','/m/0jqgx','/m/03fp41','/m/05s2s'],
 'animal':['/m/01yrx','/m/0bt9lr','/m/015p6','/m/0jbk','/m/04rky','/m/0cyf8'],
 'thing':['/m/02wbm','/m/02xwb','/m/0270h','/m/0fszt','/m/052lwg6','/m/0f4s2w','/m/0138tl','/m/0167gd','/m/0kmg4','/m/01j51','/m/014j1m','/m/0cyhj_','/m/07fbm7','/m/05zsy','/m/01x3z','/m/0242l'],
 'scene':['/m/07j7r','/m/0cgh4','/m/0k4j','/m/083wq']}
QUOTA={'flower':7000,'animal':3500,'thing':3500,'scene':2000}
d=pd.concat([pd.read_csv(f) for f in ['/tmp/g/validation-bbox.csv','/tmp/g/test-bbox.csv']])
d['split']=['validation']*0+[None]*len(d) if False else None
val=set(pd.read_csv('/tmp/g/validation-bbox.csv',usecols=['ImageID']).ImageID)
human_imgs=set(d[d.LabelName.isin(HUMAN)].ImageID)
d=d[~d.ImageID.isin(human_imgs)]
out=[]
for g,mids in GROUPS.items():
    boxes=d[d.LabelName.isin(mids)&((d.XMax-d.XMin)>=0.12)].sample(frac=1,random_state=1)
    boxes=boxes.drop_duplicates('ImageID').head(QUOTA[g])
    for b in boxes.itertuples():
        bw=b.XMax-b.XMin; bh=b.YMax-b.YMin
        s=random.uniform(0.10,min(0.35,bw,bh)) if min(bw,bh)>0.10 else min(bw,bh)
        x=random.uniform(b.XMin,b.XMax-s); y=random.uniform(b.YMin,b.YMax-s*0.75)
        out.append(dict(id=b.ImageID,split='validation' if b.ImageID in val else 'test',g='none',kind=g,box=[x,y,x+s,min(1,y+s*0.75*1.3)]))
print(len(out),{g:sum(o['kind']==g for o in out) for g in GROUPS})
json.dump(out,open('/tmp/gs/neg.json','w'))
