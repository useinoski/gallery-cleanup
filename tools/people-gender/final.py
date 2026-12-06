# Writes people_heads.bin: face-check head (512 weights, bias) then woman head
# (512 weights, bias), little-endian float32.
import numpy as np, json, hashlib
from sklearn.linear_model import LogisticRegression
sv=json.load(open('/tmp/gs/faces.json')); st=json.load(open('/tmp/gs/faces_train.json'))
Ft=np.load('/tmp/gs/Ft.npy'); Fv=np.load('/tmp/gs/Fv.npy'); Fn=np.load('/tmp/gs/Fn.npy')
F=np.concatenate([Ft,Fv]); y=np.array([e['g']=='f' for e in st+sv]).astype(int)
woman=LogisticRegression(C=0.3,max_iter=5000).fit(F,y)
face=LogisticRegression(C=1,max_iter=5000,class_weight='balanced').fit(np.concatenate([F,Fn]),np.r_[np.ones(len(F)),np.zeros(len(Fn))])
parts=[face.coef_[0],[face.intercept_[0]],woman.coef_[0],[woman.intercept_[0]]]
blob=b''.join(np.asarray(p,'<f4').tobytes() for p in parts)
open('/tmp/gs/people_heads.bin','wb').write(blob); print(len(blob),hashlib.sha256(blob).hexdigest())
f=np.frombuffer(blob,'<f4'); sig=lambda z:1/(1+np.exp(-z))
fw,fb,ww,wb=f[:512].astype(float),float(f[512]),f[513:1025].astype(float),float(f[1025])
t=np.float32(0.1).astype(float)
print('zeros face',sig(fb),'woman',sig(wb)); print('tenths face',sig(fb+t*fw.sum()),'woman',sig(wb+t*ww.sum()))
