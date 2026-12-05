import random, glob
from PIL import Image, ImageDraw, ImageFont
exec(open('/tmp/scripts/synth.py').read().split("it = Interpreter")[0])
random.seed(5)
emo = ImageFont.truetype('/usr/share/fonts/truetype/noto/NotoColorEmoji.ttf', 109)
EM = ["❤️‍🔥","🔥","❤️","😂","🥰","🌹","☕","🍰","🌸","😍","👍","🙏","💯","🎉","😢","🌙","⭐","💐"]
def with_emoji(im):
    d = ImageDraw.Draw(im)
    for _ in range(random.randint(1,6)):
        x, y = random.randint(0, im.width-130), random.randint(0, im.height-130)
        d.text((x,y), random.choice(EM), font=emo, embedded_color=True)
    return im
paths = []
for k in range(900):
    r = k % 5
    im = [lambda: chat(False), lambda: chat(True), card, doc, card][r]()
    if r == 4 or random.random() < 0.4: im = with_emoji(im)
    p = f'/tmp/synth/neg_{k}.jpg'; im.save(p, quality=88); paths.append(p)
open('/tmp/work/synth_paths.txt','w').write('\n'.join(paths))
