import tflite, numpy as np, flatbuffers
src, dst = '/tmp/models/efficientnet_lite2_int8.tflite', '/tmp/models/tahir_drink_features.tflite'
buf = bytearray(open(src,'rb').read())
m = tflite.Model.GetRootAsModel(buf, 0); sg = m.Subgraphs(0)
print('outputs', sg.OutputsAsNumpy(), 'inputs', sg.InputsAsNumpy(), 'tensor211', sg.Tensors(211).Name())
o = flatbuffers.number_types.UOffsetTFlags.py_type(sg._tab.Offset(8))
a = sg._tab.Vector(o)
assert sg.OutputsLength() == 1 and int.from_bytes(buf[a:a+4], 'little') == sg.Outputs(0)
buf[a:a+4] = (211).to_bytes(4, 'little')
open(dst,'wb').write(buf)
m2 = tflite.Model.GetRootAsModel(buf, 0); print('new outputs', m2.Subgraphs(0).OutputsAsNumpy())
from ai_edge_litert.interpreter import Interpreter
from PIL import Image
a_ = Interpreter(model_path=src, experimental_preserve_all_tensors=True); a_.allocate_tensors()
b_ = Interpreter(model_path=dst); b_.allocate_tensors()
print(b_.get_output_details())
im = np.asarray(Image.open('/tmp/userpics/lineup.jpg').convert('RGB').resize((260,260), Image.BILINEAR), np.uint8)[None]
for it in (a_, b_):
    it.set_tensor(it.get_input_details()[0]['index'], im); it.invoke()
fa = a_.get_tensor(211); fb = b_.get_tensor(b_.get_output_details()[0]['index'])
print('identical', np.array_equal(fa, fb))
