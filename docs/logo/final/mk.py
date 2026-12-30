"""NanOS logo: an N whose diagonal is the remote. Writes the app icon (vector) and the TV banner page. Run: python mk.py"""
import re
BG,W,T='#4A2C1F','#FFFFFF','#F2B48A'
TURN=-41.6                                            # the remote, 9.4 by 40.2, leaning between the two stems
bar=lambda x:f'M{x+2} 10H{x+6.6}A2 2 0 0 1 {x+8.6} 12V36A2 2 0 0 1 {x+6.6} 38H{x+2}A2 2 0 0 1 {x} 36V12A2 2 0 0 1 {x+2} 10Z'
pill=lambda w,h:f'M{24-w/2:.2f} {24-h/2+w/2:.2f}A{w/2:.2f} {w/2:.2f} 0 0 1 {24+w/2:.2f} {24-h/2+w/2:.2f}V{24+h/2-w/2:.2f}A{w/2:.2f} {w/2:.2f} 0 0 1 {24-w/2:.2f} {24+h/2-w/2:.2f}Z'
dot=lambda y,q:f'M{24-q:.2f} {y:.2f}A{q} {q} 0 1 0 {24+q:.2f} {y:.2f}A{q} {q} 0 1 0 {24-q:.2f} {y:.2f}Z'
STEMS=bar(9.5)+bar(29.9); HALO=pill(12.8,43.6); PILL=pill(9.4,40.2)
DOTS=dot(9.73,2.73)+dot(16.87,1.22)+dot(21.1,1.22)
MARK=f'<path d="{STEMS}" fill="{W}"/><g transform="rotate({TURN} 24 24)"><path d="{HALO}" fill="{BG}"/><path d="{PILL}" fill="{T}"/><path d="{DOTS}" fill="{BG}"/></g>'
open('nanos.svg','w').write(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48"><rect width="48" height="48" rx="13" fill="{BG}"/>{MARK}</svg>')
R='../../../res/'
open(R+'drawable/icon_mark.xml','w').write(f'''<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <!-- The NanOS N; its diagonal is the remote. Drawn by docs/logo/final/mk.py. -->
    <group android:scaleX="1.55" android:scaleY="1.55" android:translateX="16.8" android:translateY="16.8">
        <path android:fillColor="{W}" android:pathData="{STEMS}"/>
        <group android:rotation="{TURN}" android:pivotX="24" android:pivotY="24">
            <path android:fillColor="{BG}" android:pathData="{HALO}"/>
            <path android:fillColor="{T}" android:pathData="{PILL}"/>
            <path android:fillColor="{BG}" android:pathData="{DOTS}"/>
        </group>
    </group>
</vector>
''')
import os; os.makedirs(R+'drawable-anydpi',exist_ok=True)
open(R+'drawable-anydpi/icon.xml','w').write(f'''<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background><color android:color="{BG}"/></background>
    <foreground android:drawable="@drawable/icon_mark"/>
</adaptive-icon>
''')
open('banner.html','w').write(f'<!doctype html><meta charset=utf-8><style>@font-face{{font-family:G;src:url(../../../assets/GoogleSansFlex.ttf);font-weight:100 900}}body{{margin:0;width:1280px;height:720px;background:{BG};color:{W};display:flex;align-items:center;justify-content:center;gap:76px;font:600 208px/1 G;letter-spacing:-.025em}}svg{{height:300px}}</style><svg viewBox="9 7.8 30 32.4">{MARK}</svg><span>NanOS</span>')
