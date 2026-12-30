"""Draws the NanOS symbol concepts and the family sheet. Run: python mk.py"""
INK,CREAM,APRICOT='#14171D','#FFF6E9','#F29A5B'
def r(x,y,w,h,q,c): return f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{q}" fill="{c}"/>'
def ci(x,y,q,c): return f'<circle cx="{x}" cy="{y}" r="{q}" fill="{c}"/>'
def line(d,w,c): return f'<path d="{d}" fill="none" stroke="{c}" stroke-width="{w}" stroke-linecap="round" stroke-linejoin="round"/>'
# The home screen itself: a TV, its dock, one tile in focus.
beranda=lambda bg:r(84,120,344,272,56,INK)+r(124,276,76,64,20,CREAM)+r(222,290,64,50,16,bg)+r(308,290,64,50,16,bg)
# A house whose rooms are a TV.
rumah=lambda bg:line('M104 206L256 100L408 206',44,INK)+r(116,246,280,164,44,INK)+ci(348,362,18,CREAM)
# Dusk on a TV: the sun behind the hill, as on the first home screen.
senja=lambda bg:f'<clipPath id="K"><rect x="84" y="120" width="344" height="272" rx="56"/></clipPath>'+r(84,120,344,272,56,INK)+f'<g clip-path="url(#K)">{ci(300,262,66,CREAM)}<path d="M84 330C160 240 220 250 280 300S380 350 428 310V392H84Z" fill="{bg}"/></g><path d="M112 364" />'+f'<rect x="96" y="132" width="320" height="248" rx="44" fill="none" stroke="{INK}" stroke-width="24"/>'
musik=lambda bg:r(108,214,52,120,26,INK)+r(184,150,52,248,26,CREAM)+r(260,190,52,168,26,INK)+r(336,232,52,84,26,INK)
foto=lambda bg:r(96,112,320,288,56,INK)+ci(330,196,34,CREAM)+f'<path d="M136 344L222 226Q232 214 242 226L292 294L312 270Q322 258 332 270L378 330Q386 360 356 360H150Q126 360 136 344Z" fill="{bg}"/>'
catat=lambda bg:r(120,96,272,320,56,INK)+r(168,164,176,30,15,CREAM)+r(168,236,176,30,15,bg)+r(168,308,104,30,15,bg)
n=[0]
def svg(m,bg):
    n[0]+=1; return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512"><rect width="512" height="512" fill="{bg}"/>{m(bg)}</svg>'.replace('"K"',f'"k{n[0]}"').replace('#K)',f'#k{n[0]})')
def icon(m,bg,s): return f'<span class="i" style="width:{s}px;height:{s}px;border-radius:{s*.22:.0f}px">{svg(m,bg)}</span>'
def banner(m,bg,t): return f'<div class="b" style="background:{bg}"><span class="m">{svg(m,bg)}</span><span class="w">Nan<b>{t}</b></span></div>'
sheet=''
for k,name,m in (('1','Beranda',beranda),('2','Rumah',rumah),('3','Senja',senja)):
    open(f'simbol-{k}.svg','w').write(svg(m,APRICOT))
    s=lambda c:f'<div class="{c}">{icon(m,APRICOT,96)}{icon(m,APRICOT,48)}{icon(m,APRICOT,24)}</div>'
    sheet+=f'<h2>{k} · {name}</h2><div class="r">{icon(m,APRICOT,200)}{banner(m,APRICOT,"OS")}{s("d")}{s("l")}</div>'
fam=''.join(f'<div class="f">{icon(m,c,150)}<span class="w">Nan<b>{t}</b></span></div>' for m,c,t in ((beranda,APRICOT,'OS'),(musik,'#86B79B','Musik'),(foto,'#8CB3D9','Foto'),(catat,'#E3C45F','Catat')))
sheet+=f'<h2>Contoh keluarga (nama selain NanOS hanya contoh)</h2><div class="r">{fam}</div>'
open('perbandingan.html','w',encoding='utf-8').write(f'''<!doctype html><meta charset=utf-8><style>@font-face{{font-family:G;src:url(../../assets/GoogleSansFlex.ttf);font-weight:100 900}}
body{{margin:0;background:#2A2D33;color:#EDEDEA;font:500 20px G;padding:28px 40px}}h2{{font:500 22px G;margin:0 0 12px}}.r{{display:flex;gap:32px;align-items:center;margin-bottom:32px}}
.i{{display:block;overflow:hidden;flex:none}}svg{{display:block;width:100%;height:100%}}.b{{width:356px;height:200px;border-radius:18px;display:flex;align-items:center;justify-content:center;gap:6px;color:{INK}}}.m{{width:130px;height:130px}}.b .w{{font-size:50px}}
.w{{font-weight:450;letter-spacing:-.02em}}.w b{{font-weight:750}}.f{{display:flex;flex-direction:column;align-items:center;gap:12px;width:200px;font-size:30px}}
.d,.l{{display:flex;gap:18px;align-items:center;padding:24px;border-radius:16px;background:#0B0C0F}}.l{{background:#F3F3F1}}</style>{sheet}''')
