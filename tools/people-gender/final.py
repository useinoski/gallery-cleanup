# Trains the shipped head on every face (train sample + validation/test) and
# writes people_gender_head.bin: 512 little-endian float32 weights, then the bias.
import numpy as np, json, hashlib
from sklearn.linear_model import LogisticRegression
sv=json.load(open('/tmp/gs/faces.json')); st=json.load(open('/tmp/gs/faces_train.json'))
X=np.concatenate([np.load('/tmp/gs/Ft.npy'),np.load('/tmp/gs/Fv.npy')]); y=np.array([e['g']=='f' for e in st+sv]).astype(int)
m=LogisticRegression(C=0.3,max_iter=5000).fit(X,y)
blob=m.coef_[0].astype('<f4').tobytes()+np.array([m.intercept_[0]],'<f4').tobytes()
open('/tmp/gs/people_gender_head.bin','wb').write(blob); print(len(blob), hashlib.sha256(blob).hexdigest())
