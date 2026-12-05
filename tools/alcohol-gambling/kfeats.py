import os, sys, numpy as np, cv2
os.environ['TF_CPP_MIN_LOG_LEVEL']='3'
import keras
from concurrent.futures import ThreadPoolExecutor
name, size = sys.argv[1], int(sys.argv[2]); paths=[l.strip() for l in open(sys.argv[3])]; out=sys.argv[4]
ctor = {'v2b0': keras.applications.EfficientNetV2B0, 'v2b2': keras.applications.EfficientNetV2B2, 'v2s': keras.applications.EfficientNetV2S, 'cnxt': keras.applications.ConvNeXtTiny}[name]
m = ctor(include_top=False, weights='imagenet', pooling='avg', input_shape=(size,size,3))
def load(p):
    im = cv2.imread(p)
    if im is None: return np.zeros((size,size,3),np.uint8)
    im = cv2.cvtColor(im, cv2.COLOR_BGR2RGB); h,w=im.shape[:2]; s=640/max(h,w)
    if s<1: im=cv2.resize(im,(round(w*s),round(h*s)),interpolation=cv2.INTER_AREA)
    while im.shape[1]//2>=size and im.shape[0]//2>=size: im=cv2.resize(im,(im.shape[1]//2,im.shape[0]//2),interpolation=cv2.INTER_LINEAR)
    return cv2.resize(im,(size,size),interpolation=cv2.INTER_LINEAR)
feats=[]; B=64
with ThreadPoolExecutor(4) as ex:
    for i in range(0,len(paths),B):
        x=np.stack(list(ex.map(load, paths[i:i+B]))).astype(np.float32)
        feats.append(m.predict(x, verbose=0))
        if i % (B*50) == 0: print(name, i, flush=True)
F=np.concatenate(feats); np.save(out,F); print(name, F.shape, m.count_params())
