"""NanSplit's logo beside NanOS symbols drawn its way: grid 48, one deep color, white and one light tone."""
BG,W,T='#4A2C1F','#ffffff','#F2B48A'
def r(x,y,w,h,q,c): return f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{q}" fill="{c}"/>'
S={'1 · Beranda':r(8.5,10.5,31,17,4,W)+r(8.5,31,9,7,2.4,T)+r(19.5,31,9,7,2.4,W)+r(30.5,31,9,7,2.4,W),
'2 · Rumah':f'<path d="M9.500 19.500L24 9.500L38.500 19.500" fill="none" stroke="{T}" stroke-width="5" stroke-linecap="round" stroke-linejoin="round"/>'+r(11.5,23.5,25,15,4,W),
'3 · Senja':f'<clipPath id="k"><rect x="8.5" y="11.500" width="31" height="25" rx="5"/></clipPath><g clip-path="url(#k)">{r(8,11,32,26,0,W)}<circle cx="29" cy="24" r="6.500" fill="{BG}"/><path d="M8 30C15 23 20 24 26 28S36 32 40 28V37H8Z" fill="{T}"/></g>'}
svg=lambda m:f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48"><rect width="48" height="48" rx="13" fill="{BG}"/>{m}</svg>'
items=[('NanSplit (sudah ada)',open('nansplit.svg').read())]+[(k,svg(m)) for k,m in S.items()]
for k,m in list(S.items()): open(f'nanos-{k[0]}.svg','w').write(svg(m))
col=''.join(f'<div><i style="width:190px">{s}</i><p><i style="width:64px">{s}</i><i style="width:32px">{s}</i><i style="width:20px">{s}</i></p><b>{k}</b></div>' for k,s in items)
open('keluarga.html','w',encoding='utf-8').write(f'<!doctype html><meta charset=utf-8><style>@font-face{{font-family:G;src:url(../../assets/GoogleSansFlex.ttf);font-weight:100 900}}body{{margin:0;font:500 20px G}}section{{display:flex;gap:56px;padding:36px 44px;background:#15171b;color:#eee}}section+section{{background:#f4f4f2;color:#222}}i{{display:block}}svg{{display:block;width:100%;height:auto}}p{{display:flex;gap:16px;align-items:center;margin:20px 0}}b{{font-weight:500}}</style><section>{col}</section><section>{col}</section>')
