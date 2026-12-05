import os; os.environ['TF_CPP_MIN_LOG_LEVEL']='3'
import tensorflow as tf, keras, numpy as np
m = keras.applications.EfficientNetV2B2(include_top=False, weights='imagenet', pooling='avg', input_shape=(260,260,3))
x = np.random.RandomState(0).randint(0,256,(1,260,260,3)).astype(np.float32)
ref = m.predict(x, verbose=0)
m.export('/tmp/models/v2b2_sm', format='tf_saved_model', verbose=False)
conv = tf.lite.TFLiteConverter.from_saved_model('/tmp/models/v2b2_sm')
conv.optimizations = [tf.lite.Optimize.DEFAULT]
open('/tmp/models/effv2b2_dynint8.tflite','wb').write(conv.convert())
from ai_edge_litert.interpreter import Interpreter
it = Interpreter(model_path='/tmp/models/effv2b2_dynint8.tflite'); it.allocate_tensors()
d=it.get_input_details()[0]; print(d['shape'], d['dtype'], it.get_output_details()[0]['shape'], it.get_signature_list())
it.resize_tensor_input(d['index'], [1,260,260,3]); it.allocate_tensors()
it.set_tensor(d['index'], x); it.invoke(); out = it.get_tensor(it.get_output_details()[0]['index'])
print('cos', float((ref*out).sum()/np.linalg.norm(ref)/np.linalg.norm(out)), 'maxdiff', float(np.abs(ref-out).max()), 'size', os.path.getsize('/tmp/models/effv2b2_dynint8.tflite'))
