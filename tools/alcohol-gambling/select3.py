import json, random
src = open('/tmp/scripts/select2.py').read().replace("sel = {", "sel0 = {").replace("out=[", "#").replace("json.dump(out", "#").replace("print({k:len(v) for k,v in sel.items()})","")
exec(src)
old = json.load(open('/tmp/work/selection.json')); have = {e['id'] for e in old}
random.seed(11)
add = {'random': pick([i for i in rest if i not in have], 6000), 'hard': pick([i for i in hard if i not in have], 3000)}
new = [{'id':i,'split':split[i],'group':g,'labels':sorted(pos[i])} for g,ids in add.items() for i in ids]
json.dump(old + new, open('/tmp/work/selection.json','w')); print(len(old), len(new))
