from PIL import Image, ImageDraw, ImageFont

files = [f"img{i:02d}_{n}.png" for i, n in enumerate(
    ["home","trending","search","video","downloads","library","music","platforms","profile","settings"], start=1)]

labels = [
    "01 · Home / Discover",
    "02 · Trending",
    "03 · Search Results",
    "04 · Video & Download",
    "05 · Download Manager",
    "06 · Library / Files",
    "07 · Music Mode",
    "08 · Platforms",
    "09 · Profile / Me",
    "10 · Settings",
]

cols, rows = 2, 5
phone_w, phone_h = 470, 836          # ~9:16
gap = 30
pad = 54
title_h = 96

sheet_w = pad*2 + cols*phone_w + (cols-1)*gap
sheet_h = pad + title_h + rows*phone_h + (rows-1)*gap + pad

try:
    fb = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 36)
    fl = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 21)
except Exception:
    fb = ImageFont.load_default()
    fl = ImageFont.load_default()

bg = (238, 240, 244)
sheet = Image.new("RGB", (sheet_w, sheet_h), bg)
d = ImageDraw.Draw(sheet)

# header accent bar
d.rectangle([0, 0, sheet_w, 10], fill=(255, 45, 85))
d.text((pad, pad+14), "StreamDock \u2014 SnapTube-style UI Concepts", fill=(255, 45, 85), font=fb)
d.text((pad, pad+58), "10 screen designs  \u00b7  empty UI mockups (no backend / no logic yet)", fill=(95, 100, 110), font=fl)

for idx, (f, label) in enumerate(zip(files, labels)):
    im = Image.open(f).convert("RGB").resize((phone_w, phone_h))
    r, c = divmod(idx, cols)
    x = pad + c*(phone_w+gap)
    y = pad + title_h + r*(phone_h+gap)
    frame = Image.new("RGB", (phone_w+14, phone_h+14), (255, 255, 255))
    sheet.paste(frame, (x-7, y-7))
    sheet.paste(im, (x, y))
    d.text((x, y+phone_h+10), label, fill=(45, 48, 54), font=fl)

sheet.save("streamdock_design_sheet.png")
print("saved", sheet.size)
