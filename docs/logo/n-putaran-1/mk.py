"""NanOS: an N that is also a thing of the TV, beside NanSplit's torn N. Same grid (48), same two tones. Run: python mk.py"""
BG,W,T='#4A2C1F','#ffffff','#F2B48A'
def r(x,y,w,h,q,c): return f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{q}" fill="{c}"/>'
def poly(d,c,s=2): return f'<path d="{d}" fill="{c}" stroke="{c}" stroke-width="{s}" stroke-linejoin="round"/>'
# Left stem and diagonal in one piece; the right stem is what tells the app.
LEFT=poly('M11.4 11.4H18.2L25.2 24.2V36.6H24.700L18.8 25.800V36.6H11.4Z',W)
S={'1 · Layar':r(6.5,9,35,24.5,5,W)+poly('M16.6 15H19.700L27.900 23.300V15H31.4V27.5H28.300L20.100 19.200V27.5H16.6Z',BG,1.4)+r(16,36.3,16,3.4,1.7,T),
'2 · Ubin':LEFT+r(28.4,10.4,9.4,7.9,2.2,W)+r(27.4,19.6,11.4,8.8,2.6,T)+r(28.4,29.7,9.4,7.9,2.2,W),
'3 · Remote':LEFT+r(28.4,8.4,9.8,31.2,4.9,T)+f'<circle cx="33.3" cy="14.600" r="2.900" fill="{BG}"/><circle cx="33.3" cy="22" r="1.300" fill="{BG}"/><circle cx="33.3" cy="26.400" r="1.300" fill="{BG}"/>'}
svg=lambda m:f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48"><rect width="48" height="48" rx="13" fill="{BG}"/>{m}</svg>'
for k,m in S.items(): open(f'nanos-n{k[0]}.svg','w').write(svg(m))
items=[('NanSplit',open('nansplit.svg').read())]+[(k,svg(m)) for k,m in S.items()]
col=''.join(f'<div><i style="width:190px">{s}</i><p><i style="width:64px">{s}</i><i style="width:32px">{s}</i><i style="width:20px">{s}</i></p><b>{k}</b></div>' for k,s in items)
ban='<div style="width:190px">Di deretan aplikasi TV</div>'+''.join(f'<div class="t"><svg viewBox="5 7 39 34">{m}</svg>NanOS</div>' for m in S.values())
open('perbandingan.html','w',encoding='utf-8').write(f'<!doctype html><meta charset=utf-8><style>@font-face{{font-family:G;src:url(../../assets/GoogleSansFlex.ttf);font-weight:100 900}}body{{margin:0;font:500 20px G}}section{{display:flex;align-items:center;gap:56px;padding:32px 44px;background:#15171b;color:#eee}}.x{{background:#f4f4f2;color:#222}}i{{display:block}}svg{{display:block;width:100%;height:auto}}p{{display:flex;gap:16px;align-items:center;margin:20px 0}}.t{{width:190px;height:114px;border-radius:20px;background:{BG};color:#fff;display:flex;align-items:center;justify-content:center;gap:12px;font:600 30px G;letter-spacing:-.02em}}.t svg{{width:52px}}</style><section>{col}</section><section class=x>{col}</section><section>{ban}</section>')
