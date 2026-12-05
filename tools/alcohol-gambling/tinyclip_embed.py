import sys, torch, numpy as np
from PIL import Image
from concurrent.futures import ThreadPoolExecutor
sys.path.insert(0,'.'); from tinyclip_models import load
name, plist, out = sys.argv[1], sys.argv[2], sys.argv[3]
torch.set_num_threads(4)
m=load(name)
M=np.array([0.48145466,0.4578275,0.40821073],np.float32); S=np.array([0.26862954,0.26130258,0.27577711],np.float32)
def prep(p):
    try:
        im=Image.open(p).convert('RGB'); im.thumbnail((640,640))
        im=im.resize((224,224),Image.BILINEAR)
        return ((np.asarray(im,np.float32)/255.-M)/S).transpose(2,0,1)
    except Exception: return np.zeros((3,224,224),np.float32)
paths=[l.strip() for l in open(plist)]
F=[]
with ThreadPoolExecutor(4) as ex, torch.no_grad():
    for i in range(0,len(paths),128):
        x=torch.tensor(np.stack(list(ex.map(prep,paths[i:i+128]))))
        F.append(m.encode_image(x).numpy())
        if i%5120==0: print(name,i,flush=True)
np.save(out,np.concatenate(F)); print('done',name)
