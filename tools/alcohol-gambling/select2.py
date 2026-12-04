import csv, collections, random, json
desc = {mid: name for mid, name in csv.reader(open('/tmp/oi/oidv7-class-descriptions.csv'))}
ALC = {"Alcohol","Alcoholic beverage","Beer","Beer bottle","Beer glass","Beer stein","Beer tap","Wine","Wine bottle","Red wine","White wine","Rosé","Champagne","Sparkling wine","Cocktail","Martini","Margarita","Mojito","Whisky","Bourbon whiskey","Scotch whisky","Vodka","Rum","Gin","Tequila","Liqueur","Distilled beverage","Brandy","Cognac","Sake","Cider","Wine glass","Brewery","Winery","Pub","Bar","Bartender","Nightclub"}
STRONG = ALC - {"Wine glass","Bar","Bartender","Nightclub","Pub","Winery","Brewery"}
GAM = {"Casino","Gambling","Poker","Playing card","Card game","Slot machine"}
HARD = {"Drink","Coffee cup","Tea","Juice","Soft drink","Water","Bottle","Cup","Drinkware","Cola","Iced tea","Lemonade","Milkshake","Smoothie","Non-alcoholic beverage","Glass bottle","Plastic bottle","Restaurant","Party","Food","Money","Cash","Banknote","Board game","Tabletop game","Tableware","Highball glass","Tumbler","Stemware","Dice"}
pos = collections.defaultdict(set); split = {}
files = [('validation','/tmp/oi/oidv7-val-annotations-human-imagelabels.csv',True),('test','/tmp/oi/oidv7-test-annotations-human-imagelabels.csv',True),('train','/tmp/oi/train-subset.csv',False)]
for sp, f, header in files:
    r = csv.reader(open(f))
    if header: next(r)
    for img, src, mid, conf in r:
        split.setdefault(img, sp)
        if conf == '1' and mid in desc: pos[img].add(desc[mid])
full = {i for i in split if split[i] != 'train'}
alc = sorted(i for i in split if pos[i] & STRONG)
gam = sorted(i for i in split if pos[i] & GAM)
nonalc = sorted(i for i in split if "Non-alcoholic beverage" in pos[i] and not pos[i] & (ALC|GAM))
hard = sorted(i for i in full if pos[i] & HARD and not pos[i] & (ALC|GAM))
rest = sorted(i for i in full if not pos[i] & (ALC|GAM|HARD))
print('alc',len(alc),'gam',len(gam),'nonalc',len(nonalc),'hard',len(hard),'rest',len(rest))
print(collections.Counter(n for i in gam for n in pos[i]&GAM))
random.seed(7)
def pick(l,k): l=list(l); random.shuffle(l); return l[:k]
sel = {'alcohol': pick(alc,2600), 'gambling': pick(gam,1200), 'nonalc': pick(nonalc,800), 'hard': pick(hard,2400), 'random': pick(rest,2400)}
out=[{'id':i,'split':split[i],'group':g,'labels':sorted(pos[i])} for g,ids in sel.items() for i in ids]
json.dump(out, open('/tmp/work/selection.json','w'))
print({k:len(v) for k,v in sel.items()})
