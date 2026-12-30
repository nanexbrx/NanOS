"""NanOS: an N that is also a thing of the TV, beside NanSplit's torn N. Same grid (48), same two tones. Run: python mk.py"""
BG,W,T='#4A2C1F','#ffffff','#F2B48A'
def r(x,y,w,h,q,c): return f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{q}" fill="{c}"/>'
def poly(d,c,s=2): return f'<path d="{d}" fill="{c}" stroke="{c}" stroke-width="{s}" stroke-linejoin="round"/>'
def remote(x,y,w,h,turn=''):
    c=x+w/2
    return f'<g {turn}>'+r(x,y,w,h,w/2,T)+f'<circle cx="{c}" cy="{y+w*.62}" r="{w*.29}" fill="{BG}"/>'+''.join(f'<circle cx="{c}" cy="{y+w*k}" r="{w*.13}" fill="{BG}"/>' for k in (1.38,1.83))+'</g>'
halo=lambda x,y,w,h,g,turn='':f'<g {turn}>'+r(x-g,y-g,w+2*g,h+2*g,w/2+g,BG)+'</g>'
TURN='transform="rotate(-33 24 24)"'
S={'A · Remote miring':r(9.5,10,8.6,28,2,W)+r(29.9,10,8.6,28,2,W)+halo(19.3,5.5,9.4,37,1.7,TURN)+remote(19.3,5.5,9.4,37,TURN),
'B · Menyambung':poly('M11 11H18.6L31 30V37L18.6 21V37H11Z',W)+remote(28,9,10,30),
'C · Runcing':poly('M11 11H18L33 34V37H31.500L18.4 20.500V37H11Z',W)+halo(29,8.8,9.6,30.4,1.7)+remote(29,8.8,9.6,30.4)}
svg=lambda m:f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48"><rect width="48" height="48" rx="13" fill="{BG}"/>{m}</svg>'
for k,m in S.items(): open(f'remote-{k[0].lower()}.svg','w').write(svg(m))
items=[('NanSplit',open('nansplit.svg').read())]+[(k,svg(m)) for k,m in S.items()]
col=''.join(f'<div><i style="width:190px">{s}</i><p><i style="width:64px">{s}</i><i style="width:32px">{s}</i><i style="width:20px">{s}</i></p><b>{k}</b></div>' for k,s in items)
ban='<div style="width:190px">Di deretan aplikasi TV</div>'+''.join(f'<div class="t"><svg viewBox="5 7 39 34">{m}</svg>NanOS</div>' for m in S.values())
open('perbandingan.html','w',encoding='utf-8').write(f'<!doctype html><meta charset=utf-8><style>@font-face{{font-family:G;src:url(../../assets/GoogleSansFlex.ttf);font-weight:100 900}}body{{margin:0;font:500 20px G}}section{{display:flex;align-items:center;gap:56px;padding:32px 44px;background:#15171b;color:#eee}}.x{{background:#f4f4f2;color:#222}}i{{display:block}}svg{{display:block;width:100%;height:auto}}p{{display:flex;gap:16px;align-items:center;margin:20px 0}}.t{{width:190px;height:114px;border-radius:20px;background:{BG};color:#fff;display:flex;align-items:center;justify-content:center;gap:12px;font:600 30px G;letter-spacing:-.02em}}.t svg{{width:52px}}</style><section>{col}</section><section class=x>{col}</section><section>{ban}</section>')
