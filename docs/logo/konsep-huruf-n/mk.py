"""Draws the logo concepts and one sheet to compare them. Run: python mk.py"""
import os
INK,CREAM,APRICOT='#14171D','#F4EFE6','#F29A5B'
A=lambda c:f'''<path fill="{c}" fill-rule="evenodd" d="M132 132H190L336 278V150Q336 132 354 132H380Q424 132 424 176V336Q424 380 380 380H322L176 234V362Q176 380 158 380H132Q88 380 88 336V176Q88 132 132 132Z"/>'''
def B(l,r,d,o):
    L='<rect x="112" y="104" width="92" height="304" rx="46"/>'; R='<rect x="308" y="104" width="92" height="304" rx="46"/>'
    D='<path d="M125.5 182.5A46 46 0 0 1 190.5 117.5L386.500 329.500A46 46 0 0 1 321.500 394.500Z"/>'
    return f'''<clipPath id="k">{D}</clipPath><g fill="{l}">{L}</g><g fill="{r}">{R}</g><g fill="{d}">{D}</g><g fill="{o}" clip-path="url(#k)">{L}{R}</g>'''
def C(t,f):
    out=''
    for c,r in [(0,0),(0,1),(0,2),(0,3),(3,0),(3,1),(3,2),(3,3),(1,1),(2,2)]:
        x,y,w,h=100+c*80,116+r*72,72,64
        out+=f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="16" fill="{f if (c,r) in((1,1),(2,2)) else t}"/>'
    return out
marks={'a':('Layar',A(INK),APRICOT,A(CREAM)),'b':('Kaca',B(CREAM,CREAM,APRICOT,'#B9592A'),INK,None),'c':('Ubin',C(CREAM,APRICOT),'#1D3B3A',None)}
sheet=''
for k,(name,m,bg,_) in marks.items():
    svg=f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512"><rect width="512" height="512" fill="{bg}"/>{m}</svg>'
    open(f'konsep-{k}.svg','w').write(svg)
    ink=INK if k=='a' else CREAM
    small=svg.replace('id="k"',f'id="k{k}"').replace('#k)',f'#k{k})')
    icon=lambda s,x='':f'<span class="i" style="width:{s}px;height:{s}px;border-radius:{s*.22:.0f}px;{x}">{small}</span>'
    banner=f'<div class="b" style="background:{bg};color:{ink}"><svg viewBox="70 84 372 344" height="96">{small.split("/>",1)[1].replace("</svg>","")}</svg><b>NanOS</b></div>'
    sheet+=f'<section><h2>{k.upper()} · {name}</h2><div class="r">{icon(240)}{banner}<div class="d">{icon(96)}{icon(48)}{icon(24)}</div><div class="l">{icon(96)}{icon(48)}{icon(24)}</div></div></section>'
open('perbandingan.html','w',encoding='utf-8').write(f'''<!doctype html><meta charset=utf-8><style>@font-face{{font-family:G;src:url(../../assets/GoogleSansFlex.ttf);font-weight:100 900}}
body{{margin:0;background:#2A2D33;color:#EDEDEA;font:500 20px G;padding:32px 40px}}h2{{font:500 22px G;margin:0 0 14px}}section{{margin-bottom:36px}}.r{{display:flex;gap:32px;align-items:center}}
.i{{display:block;overflow:hidden;flex:none}}.i svg{{display:block;width:100%;height:100%}}.b{{width:426px;height:240px;border-radius:20px;display:flex;align-items:center;justify-content:center;gap:20px}}.b b{{font:600 66px G;letter-spacing:-.02em}}
.d,.l{{display:flex;gap:18px;align-items:center;padding:24px;border-radius:16px;background:#0B0C0F}}.l{{background:#F3F3F1}}</style>{sheet}''')
