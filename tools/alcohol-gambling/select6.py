import json, random
src=open('/home/user/gallery-cleanup/tools/alcohol-gambling/select2.py').read().replace("sel = {","sel0 = {").replace("out=[","#").replace("json.dump(out","#").replace("print({k:len(v) for k,v in sel.items()})","")
exec(src)
P={'Selfie','Human face','Portrait','Smile','Facial hair','Beard','Head','Forehead','Chin','Cheek','Eyebrow','Fun','Friendship','Gentleman','Man','Woman','Youth','Cool'}
old={e['id'] for e in json.load(open('/tmp/work/selection.json'))}
c=[i for i in split if pos[i]&P and not pos[i]&(ALC|GAM|HARD) and i not in old and split[i]!='train']
print('candidates',len(c), 'selfie', sum('Selfie' in pos[i] for i in c))
random.seed(44); random.shuffle(c)
selfie=[i for i in c if 'Selfie' in pos[i]]; rest=[i for i in c if 'Selfie' not in pos[i]]
ids=(selfie+rest)[:4500]
json.dump([{'id':i,'split':split[i],'group':'people2','labels':sorted(pos[i])} for i in ids],open('/tmp/v4/people2.json','w'))
