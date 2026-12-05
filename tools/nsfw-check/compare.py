import json, numpy as np
S=json.load(open('/tmp/nsfw/scores2.json'))
G=['swim','foot','people','anime','text','synthtext']
def lvl(x, sens, imm, gate, guard):
    n=x['nsfw']
    if gate and (x['anime']>=.97 or x['flat']>=gate):
        return 'N' if n>=guard else None
    return 'N' if n>=sens else ('S' if n>=imm else None)
cfgs={'now Balanced .85/.50':(.85,.50,None,1),'now Relaxed .95/.70':(.95,.70,None,1),
 'new Strict .80/.50 +gate':(.80,.50,.75,.93),'new Balanced .90/.75 +gate':(.90,.75,.75,.93),'new Relaxed .93/.85 +gate':(.93,.85,.75,.94),
 'Balanced .90/.75 gate flat.6':(.90,.75,.6,.93)}
for name,c in cfgs.items():
    row=[]
    for g in G:
        v=[lvl(x,*c) for x in S if x['group']==g]
        row.append(f"{np.mean([r=='N' for r in v])*100:4.1f}/{np.mean([r is not None for r in v])*100:4.1f}")
    print(f'{name:30}',' '.join(f'{r:>11}' for r in row))
print(' '*30,' '.join(f'{g:>11}' for g in G), '(Nudity% / either%)')
print('--- with second look min(crop,squash)')
for x in S: x['nsfw0']=x['nsfw']; x['nsfw']=min(x['nsfw0'],x['squash'])
for name,c in cfgs.items():
    row=[]
    for g in G:
        v=[lvl(x,*c) for x in S if x['group']==g]
        row.append(f"{np.mean([r=='N' for r in v])*100:4.1f}/{np.mean([r is not None for r in v])*100:4.1f}")
    print(f'{name:30}',' '.join(f'{r:>11}' for r in row))
