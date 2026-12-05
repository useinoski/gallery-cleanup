import numpy as np, random, json, cv2, glob
from PIL import Image, ImageDraw, ImageFont
from ai_edge_litert.interpreter import Interpreter
random.seed(1)
fonts = [f for f in glob.glob('/usr/share/fonts/**/*.ttf', recursive=True) if 'DejaVu' in f or 'Free' in f][:8]
words = "salam brother how are you today inshallah we meet after jumuah please send the file meeting tomorrow at ten okay thanks love you mom dinner is ready call me back the quick brown fox jumps over lazy dog price total order delivered".split()
def sentence(n): return ' '.join(random.choice(words) for _ in range(n))
def chat(dark):
    W,H=1080,2340; bg=(17,27,33) if dark else random.choice([(236,229,221),(255,255,255),(240,242,245)])
    im=Image.new('RGB',(W,H),bg); d=ImageDraw.Draw(im); f=ImageFont.truetype(random.choice(fonts), random.randint(36,48))
    d.rectangle([0,0,W,200], fill=random.choice([(0,128,105),(31,44,52),(255,255,255),(0,132,255)]))
    y=240
    while y<H-300:
        mine=random.random()<0.5; txt=sentence(random.randint(2,12)); w=min(800, 30+len(txt)*22); h=60+ (len(txt)*22//760)*55
        x=W-w-40 if mine else 40
        col=((0,92,75) if dark else (220,248,198)) if mine else ((32,44,51) if dark else (255,255,255))
        d.rounded_rectangle([x,y,x+w,y+h+40],radius=25,fill=col)
        d.multiline_text((x+25,y+20), '\n'.join([txt[i:i+34] for i in range(0,len(txt),34)]), fill=(230,230,230) if dark else (20,20,20), font=f)
        y+=h+80
    return im
def card():
    W,H=random.choice([(1080,1080),(1080,1350),(1080,1920)]); c=tuple(random.randint(0,255) for _ in range(3))
    im=Image.new('RGB',(W,H),c); d=ImageDraw.Draw(im); f=ImageFont.truetype(random.choice(fonts), random.randint(60,110))
    tc=(255,255,255) if sum(c)<380 else (0,0,0); txt=sentence(random.randint(5,14))
    d.multiline_text((80,H//3), '\n'.join([txt[i:i+16] for i in range(0,len(txt),16)]), fill=tc, font=f)
    return im
def doc():
    W,H=1080,2340; im=Image.new('RGB',(W,H),(255,255,255)); d=ImageDraw.Draw(im); f=ImageFont.truetype(random.choice(fonts), 34)
    for y in range(150,H-150,52): d.text((70,y), sentence(9), fill=(30,30,30), font=f)
    return im
it = Interpreter(model_path='/tmp/models/tahir_drink_features.tflite'); it.allocate_tensors()
heads=json.load(open('/tmp/work/heads.json'))
def score(pil):
    pil.thumbnail((640,640)); im=np.asarray(pil)
    while im.shape[1]//2>=260 and im.shape[0]//2>=260: im=cv2.resize(im,(im.shape[1]//2,im.shape[0]//2),interpolation=cv2.INTER_LINEAR)
    im=cv2.resize(im,(260,260),interpolation=cv2.INTER_LINEAR)
    it.set_tensor(it.get_input_details()[0]['index'], im[None].astype(np.uint8)); it.invoke()
    f=(it.get_tensor(it.get_output_details()[0]['index']).reshape(-1).astype(np.float32)+128)*0.0235294122248888
    return [float(1/(1+np.exp(-(f@np.array(heads[t]['w'])+heads[t]['b'])))) for t in ('alcohol','gambling')]
res={}
for kind,fn in [('chat_light',lambda:chat(False)),('chat_dark',lambda:chat(True)),('text_card',card),('document',doc)]:
    s=np.array([score(fn()) for _ in range(75)])
    res[kind]=s; print(kind, 'alcohol max %.3f flagged %d/75'%(s[:,0].max(), (s[:,0]>=0.8).sum()), 'gambling max %.3f flagged %d/75'%(s[:,1].max(), (s[:,1]>=0.95).sum()))
card().save('/tmp/synth/card.jpg'); chat(False).save('/tmp/synth/chat.jpg')
