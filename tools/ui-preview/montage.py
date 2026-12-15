import sys
from PIL import Image, ImageDraw, ImageFont
# montage.py out.png scale img1 img2 ...
out, scale, files = sys.argv[1], float(sys.argv[2]), sys.argv[3:]
ims = [Image.open(f).convert("RGB") for f in files]
ims = [im.resize((int(im.width*scale), int(im.height*scale)), Image.LANCZOS) for im in ims]
gap = 16
W = sum(im.width for im in ims) + gap*(len(ims)+1)
Hh = max(im.height for im in ims) + gap*2 + 20
sheet = Image.new("RGB", (W, Hh), (60, 64, 72))
d = ImageDraw.Draw(sheet)
x = gap
for f, im in zip(files, ims):
    sheet.paste(im, (x, gap + 20))
    d.text((x, 4), f.split('/')[-1], fill=(230, 230, 230))
    x += im.width + gap
sheet.save(out)
