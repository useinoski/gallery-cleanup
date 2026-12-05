import csv, random, json, collections
random.seed(7)
names = {r[0]: r[1] for r in csv.reader(open('/tmp/nsfw/oidv7-class-descriptions.csv'))}
inv = {v: k for k, v in names.items()}
groups = {
 'foot': ['Human foot','Barefoot','Toe','Foot'],
 'anime': ['Anime','Cartoon','Animation','Comics','Fictional character','Drawing','Illustration'],
 'text': ['Text','Screenshot'],
 'people': ['Selfie','Human face','Woman','Man','Girl','Boy','Person','Child','Smile'],
 'swim': ['Bikini','Swimwear'],
}
gid = {g: {inv[n] for n in ns if n in inv} for g, ns in groups.items()}
pos = collections.defaultdict(set); split = {}
for sp in ['validation','test']:
    for r in csv.DictReader(open(f'/tmp/nsfw/{sp}-annotations-human-imagelabels.csv')):
        if r['Confidence'] != '1': continue
        split[r['ImageID']] = sp
        pos[r['ImageID']].add(r['LabelName'])
swimids = gid['swim']
sel = []
for g, ids in gid.items():
    c = [i for i, ls in pos.items() if ls & ids and (g == 'swim' or not ls & swimids)]
    random.shuffle(c)
    n = {'people': 1500}.get(g, 1000)
    print(g, len(c))
    sel += [{'id': i, 'split': split[i], 'group': g} for i in c[:n]]
seen=set(); out=[]
for e in sel:
    if e['id'] in seen: continue
    seen.add(e['id']); out.append(e)
json.dump(out, open('/tmp/nsfw/selection.json','w')); print(len(out))
