import numpy as np, json, sys, os
from PIL import Image
from multiprocessing import Pool
from ai_edge_litert.interpreter import Interpreter
CFG = {
 'eff8': ('/tmp/models/efficientnet_lite2_int8.tflite', 260, 211, lambda x: x),
 'eff': ('/tmp/models/efficientnet_lite2_float32.tflite', 260, 211, lambda x: (x-127.5)/127.5),
 'mnv3a': ('/tmp/models/mobilenet_v3_large_float32.tflite', 224, None, lambda x: x/255.0),
 'mnv3b': ('/tmp/models/mobilenet_v3_large_float32.tflite', 224, None, lambda x: (x-127.5)/127.5),
}
def init(name):
    global it, cfg, inp, outi
    cfg = CFG[name]
    it = Interpreter(model_path=cfg[0], experimental_preserve_all_tensors=cfg[2] is not None, num_threads=1); it.allocate_tensors()
    inp = it.get_input_details()[0]['index']; outi = cfg[2] if cfg[2] is not None else it.get_output_details()[0]['index']
def feat(p):
    im = np.asarray(Image.open(p).convert('RGB').resize((cfg[1],cfg[1]), Image.BILINEAR), np.float32)
    d = it.get_input_details()[0]
    it.set_tensor(inp, cfg[3](im)[None].astype(d['dtype'])); it.invoke()
    t = it.get_tensor(outi).reshape(-1).astype(np.float32)
    q = [x for x in it.get_tensor_details() if x['index']==outi][0]['quantization']
    if q[0]: t = (t - q[1]) * q[0]
    return t
if __name__ == '__main__':
    name = sys.argv[1]
    sel = json.load(open('/tmp/work/selection.json'))
    paths = [f"/tmp/imgs/{e['id']}.jpg" for e in sel] + ['/tmp/userpics/whisky.jpg', '/tmp/userpics/lineup.jpg']
    with Pool(4, init, (name,)) as pool:
        F = np.stack(pool.map(feat, paths, chunksize=32))
    np.save(f'/tmp/work/F_{name}.npy', F); print(name, F.shape)
