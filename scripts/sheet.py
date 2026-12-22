"""Собирает снимки проверки в общие листы и печатает их в журнал сборки (base64)."""
import base64, glob, io, os, sys
from PIL import Image, ImageDraw
def sheet(name, files, tw, cols):
    ims = []
    for f in files:
        i = Image.open(f).convert('RGBA'); bg = Image.new('RGB', i.size, (90, 120, 150)); bg.paste(i, mask=i.split()[3])
        ims.append((os.path.basename(f)[:-4], bg.resize((tw, round(i.height * tw / i.width)))))
    x = y = rh = 0; out = Image.new('RGB', (cols * (tw + 8), 9000), (40, 40, 40)); d = ImageDraw.Draw(out)
    for k, (n, i) in enumerate(ims):
        if k % cols == 0 and k: y += rh + 22; x = rh = 0
        d.text((x + 2, y + 2), n, fill='white'); out.paste(i, (x, y + 14)); x += tw + 8; rh = max(rh, i.height)
    b = io.BytesIO(); out.crop((0, 0, out.width, y + rh + 16)).save(b, 'JPEG', quality=72)
    s = base64.b64encode(b.getvalue()).decode()
    for i in range(0, len(s), 3000): print(f'IMG:{name}:{s[i:i+3000]}')
sheet('full', sorted(glob.glob('shots/full-*.png')), 340, 4)
sheet('empty', sorted(glob.glob('shots/empty-*.png')), 240, 5)
sheet('app', sorted(glob.glob('shots/app-*.png')), 400, 3)
for l in open('shots/steam.json'): print('STEAM:' + l.rstrip())
