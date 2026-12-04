import numpy as np, json, cv2
from multiprocessing import Pool
from ai_edge_litert.interpreter import Interpreter
heads = json.load(open('/tmp/work/heads.json'))
sel = json.load(open('/tmp/work/selection.json'))
rng = np.random.default_rng(0); idx = rng.choice(len(sel), 3000, replace=False)
def init():
    global it
    it = Interpreter(model_path='/tmp/models/tahir_drink_features.tflite', num_threads=1); it.allocate_tensors()
def feat(p):
    im = cv2.cvtColor(cv2.imread(p), cv2.COLOR_BGR2RGB)
    while im.shape[1]//2 >= 260 and im.shape[0]//2 >= 260:
        im = cv2.resize(im, (im.shape[1]//2, im.shape[0]//2), interpolation=cv2.INTER_LINEAR)
    im = cv2.resize(im, (260,260), interpolation=cv2.INTER_LINEAR)
    it.set_tensor(it.get_input_details()[0]['index'], im[None].astype(np.uint8)); it.invoke()
    q = it.get_tensor(it.get_output_details()[0]['index']).reshape(-1).astype(np.float32)
    return (q + 128) * 0.0235294122248888
paths = [f"/tmp/imgs/{sel[i]['id']}.jpg" for i in idx] + ['/tmp/userpics/whisky.jpg','/tmp/userpics/lineup.jpg']
with Pool(4, init) as pool: Fc = np.stack(pool.map(feat, paths, chunksize=32))
Fp = np.load('/tmp/work/F_eff8.npy')[list(idx)+[-2,-1]]
g = np.array([sel[i]['group'] for i in idx])
for task in ['alcohol','gambling']:
    h = heads[task]; w = np.array(h['w']); 
    sp = 1/(1+np.exp(-(Fp@w+h['b']))); sc = 1/(1+np.exp(-(Fc@w+h['b'])))
    t = 0.80 if task=='alcohol' else h['threshold']
    print(task, 'mean|diff|', np.abs(sp-sc)[:-2].mean().round(4), 'agree', ((sp>=t)==(sc>=t))[:-2].mean().round(4), 'user pil', sp[-2:].round(3), 'user cv', sc[-2:].round(3))
