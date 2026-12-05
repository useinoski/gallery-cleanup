import numpy as np, json, sys, cv2
from multiprocessing import Pool
from ai_edge_litert.interpreter import Interpreter
def init():
    global it
    it = Interpreter(model_path='/tmp/models/tahir_drink_features.tflite', num_threads=1); it.allocate_tensors()
def feat(p):
    im = cv2.imread(p)
    if im is None: return np.zeros(1280, np.float32)
    im = cv2.cvtColor(im, cv2.COLOR_BGR2RGB)
    h, w = im.shape[:2]; s = 640 / max(h, w)
    if s < 1: im = cv2.resize(im, (round(w*s), round(h*s)), interpolation=cv2.INTER_AREA)
    while im.shape[1]//2 >= 260 and im.shape[0]//2 >= 260:
        im = cv2.resize(im, (im.shape[1]//2, im.shape[0]//2), interpolation=cv2.INTER_LINEAR)
    im = cv2.resize(im, (260,260), interpolation=cv2.INTER_LINEAR)
    it.set_tensor(it.get_input_details()[0]['index'], im[None].astype(np.uint8)); it.invoke()
    q = it.get_tensor(it.get_output_details()[0]['index']).reshape(-1).astype(np.float32)
    return (q + 128) * 0.0235294122248888
if __name__ == '__main__':
    paths = [l.strip() for l in open(sys.argv[1])]
    with Pool(4, init) as pool: F = np.stack(pool.map(feat, paths, chunksize=64))
    np.save(sys.argv[2], F); print(F.shape)
