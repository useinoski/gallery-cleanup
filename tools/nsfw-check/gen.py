import random
src = open('/home/user/gallery-cleanup/tools/alcohol-gambling/synth.py').read().split("it = Interpreter")[0]
src = src.replace("from ai_edge_litert.interpreter import Interpreter","")
exec(src)
random.seed(11)
for k in range(300):
    im = [lambda: chat(False), lambda: chat(True), card, doc][k % 4]()
    im.thumbnail((640,640)); im.save(f'/tmp/nsfw/synth/s{k}.jpg', quality=88)
