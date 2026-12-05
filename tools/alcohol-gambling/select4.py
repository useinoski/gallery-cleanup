import json, random
src = open('/tmp/scripts/select2.py').read().replace("sel = {", "sel0 = {").replace("out=[", "#").replace("json.dump(out", "#").replace("print({k:len(v) for k,v in sel.items()})","")
exec(src)
old = json.load(open('/tmp/work/selection.json')); have = {e['id'] for e in old}
WANT = {"Selfie","Coffee","Coffee cup","Flower","Eating","Food","Smile","Night","Darkness","Portrait","Restaurant","Dinner","Tea","Face","Human face","Fun","Dessert","Cuisine","Emoticon","Text","Font","Heart","Fire","Flame","Candle","Lighting","Snapshot"}
cand = [i for i in full if i not in have and pos[i] & WANT and not pos[i] & (ALC|GAM)]
print('candidates', len(cand))
random.seed(21)
add = pick(cand, 9000)
new = [{'id':i,'split':split[i],'group':'hard2','labels':sorted(pos[i])} for i in add]
json.dump(old + new, open('/tmp/work/selection.json','w')); print(len(old), len(new))
