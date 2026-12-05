import json, random
src = open('/tmp/scripts/select2.py').read().replace("sel = {", "sel0 = {").replace("out=[", "#").replace("json.dump(out", "#").replace("print({k:len(v) for k,v in sel.items()})","")
exec(src)
old = json.load(open('/tmp/work/selection.json')); have = {e['id'] for e in old}
random.seed(33)
add = pick([i for i in alc if i not in have], 3500)
new = [{'id':i,'split':split[i],'group':'alcohol','labels':sorted(pos[i])} for i in add]
json.dump(old + new, open('/tmp/work/selection.json','w')); print(len(old), len(new))
