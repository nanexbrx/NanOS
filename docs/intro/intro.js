// The NanOS intro, as a pure function of time. src/.../Intro.java is a port of this file.
const BLACK='#0B0807',BG='#4A2C1F',SHADE='#3A2117',W='#FFFFFF',T='#F2B48A';
const K=11, OUT=3.3, EXIT=0.6;                // px per logo unit; when the way out starts; how long it takes
const c01=x=>Math.max(0,Math.min(1,x)), seg=(t,a,b)=>c01((t-a)/(b-a)), lerp=(a,b,x)=>a+(b-a)*x;
const out=x=>1-Math.pow(1-x,3), inOut=x=>x<.5?4*x*x*x:1-Math.pow(-2*x+2,3)/2, hump=x=>Math.sin(Math.PI*c01(x));
const spring=(t,w,d)=>t<=0?0:1-Math.exp(-d*t)*Math.cos(w*t), ring=(t,w,d)=>t<=0?0:Math.exp(-d*t)*Math.sin(w*t);

function pose(t){
  const p={};
  p.dot=1.3*spring(t-.05,17,9)*(1+.35*hump(seg(t,.24,.40)));
  p.world=inOut(seg(t,.42,.86));
  // the standby light stretches into the remote; it reaches further when it leans
  const g=spring(t-.48,17,9), j=seg(t,1.90,2.20), jump=j*j*(3-2*j);
  p.full=Math.min(1,g);
  p.h=lerp(2*p.dot,lerp(32,40.2,jump),g); p.w=lerp(2*p.dot,9.4,g>1?2-g:g);
  // it starts at each thud, crouches, somersaults and lands leaning between the stems: the N
  const startle=hump(seg(t,1.29,1.43))*1.5+hump(seg(t,1.47,1.60))*1.2;
  p.lift=startle+15*4*j*(1-j);
  const crouch=hump(seg(t,.90,1.04))*.08+hump(seg(t,1.72,1.92))*.20, land=ring(t-1.43,20,14)*.08+ring(t-1.60,20,14)*.07+ring(t-2.20,19,10)*.12;
  p.sy=1-crouch-land+.10*hump(j);
  p.turn=-401.6*jump+3.5*ring(t-2.20,15,8)+3*hump(seg(t,1.28,1.44))-3*hump(seg(t,1.46,1.62));
  p.j=jump;
  // the eye: up at what falls, left, right, then at you
  const up=out(seg(t,.86,.94))*(1-out(seg(t,1.24,1.32))), left=out(seg(t,1.28,1.34))*(1-out(seg(t,1.42,1.48))), right=out(seg(t,1.44,1.50))*(1-out(seg(t,1.64,1.72)));
  p.ex=-.7*up-1.6*left+1.6*right; p.ey=-1.2*up+.4*(left+right);
  p.eye=spring(t-.66,18,9)*(1+.14*hump(seg(t,1.28,1.46)));
  const blink=Math.max(hump(seg(t,.76,.84)),hump(seg(t,1.70,1.80)),hump(seg(t,2.84,2.98)));
  p.lid=1-.92*blink;
  p.b1=spring(t-.74,18,9); p.b2=spring(t-.80,18,9);
  // the stems fall one after the other, and give way a little when the remote lands on them
  const push=ring(t-2.20,16,8);
  p.stems=[[13.8,1.02,1.28,-1],[34.2,1.19,1.45,1]].map(([x,a,b,side])=>{ const f=seg(t,a,b);
    return {x:x+side*1.3*push, fall:-62*(1-f*f), sy:1-ring(t-b,18,10)*.17+(f>0&&f<1?.06:0), lean:side*4*push, x0:x}; });
  p.shake=(ring(t-1.28,60,14)+ring(t-1.45,60,14))*4+ring(t-2.20,55,16)*3;
  // the name comes out from behind the right stem
  p.slide=inOut(seg(t,2.36,2.84));
  p.letters=[.12,.09,.06,.03,0].map(d=>out(seg(t,2.44+d,2.88+d)));
  p.shade=(1-seg(t,2.0,2.3))*seg(t,.55,.7);
  return p;
}

// e: how far out through the button, 0..1
function draw(c,t,e,home){
  const p=pose(t), text='NanOS', size=229;
  c.setTransform(1,0,0,1,0,0); if(home) c.drawImage(home,0,0,1920,1080); else c.clearRect(0,0,1920,1080);
  c.font=`600 ${size}px G`;
  const track=-.025*size, adv=[...text].map(x=>c.measureText(x).width+track), total=adv.reduce((a,b)=>a+b,0)-track;
  const gap=84, half=14.9*K, cx=lerp(960,960-(2*half+gap+total)/2+half,p.slide), cy=540+p.shake;
  // the remote turns about its middle; standing, its foot is on the floor
  const rad=p.turn*Math.PI/180, ph=p.h*p.sy, pw=p.w*(1+(1-p.sy)*.8);
  const mid=lerp(24,lerp(38-ph/2,24,p.j),p.full)-p.lift;
  const lx=p.ex*p.full, ly=lerp(0,-p.h/2+5.83+p.ey,p.full)*p.sy;
  const px=cx+(lx*Math.cos(rad)-ly*Math.sin(rad))*K, py=cy+(mid+lx*Math.sin(rad)+ly*Math.cos(rad)-24)*K;
  // the camera: close while they play, back for the name, then into the eye
  const fly=Math.exp(Math.log(50)*Math.pow(e,1.7)), m=inOut(c01(e*1.5)), z=lerp(1.45,1,p.slide), s=fly*z;
  const ox=lerp(960+(px-960)*z,960,m), oy=lerp(540+(py-540)*z,540,m), X=x=>ox+(x-px)*s, Y=y=>oy+(y-py)*s;
  const hole=e>0?Math.max(2.73*p.eye*K*s,p.eye<.5?48*e*s:0):0;
  const reset=()=>c.setTransform(1,0,0,1,0,0);
  c.fillStyle=p.world<1?BLACK:BG; c.beginPath(); c.rect(0,0,1920,1080); if(hole>0) c.arc(ox,oy,hole,0,7); c.fill('evenodd');
  if(p.world>0&&p.world<1&&!hole){ c.fillStyle=BG; c.beginPath(); c.arc(960,540,p.world*1130,0,7); c.fill(); }
  if(e<.35){
    if(p.shade>0){ c.fillStyle=SHADE; c.globalAlpha=p.shade;
      const sh=(x,w)=>{ c.beginPath(); c.ellipse(X(cx+(x-24)*K),Y(cy+15.4*K),w*K*s,1.05*K*s,0,0,7); c.fill(); };
      sh(24,6*(1-p.lift*.035)*p.full); p.stems.forEach(q=>{ if(q.fall>-62) sh(q.x0,5.6*(1+q.fall/62*.75)); }); c.globalAlpha=1; }
    if(p.letters[4]>0){ c.save(); c.beginPath(); c.rect(X(cx+13.5*K),0,1920*s,1080); c.clip();
      let x=cx+half+gap; c.fillStyle=W;
      [...text].forEach((ch,i)=>{ c.setTransform(s,0,0,s,X(x-(1-p.letters[i])*(total+gap)),Y(540+.357*size)); c.fillText(ch,0,0); x+=adv[i]; }); c.restore(); }
  }
  // the left stem stands behind the button, and must not close the hole
  c.save(); if(hole>0){ reset(); c.beginPath(); c.rect(0,0,1920,1080); c.arc(ox,oy,hole+1,0,7); c.clip('evenodd'); }
  p.stems.forEach(q=>{ if(q.fall<=-62) return; reset(); c.translate(X(cx+(q.x-24)*K),Y(cy+(14+q.fall)*K)); c.rotate(q.lean*Math.PI/180); c.scale(K*s*(1+(1-q.sy)*.8),K*s*q.sy);
    c.fillStyle=W; c.beginPath(); c.roundRect(-4.3,-28,8.6,28,2); c.fill(); });
  c.restore();
  if(p.dot<=0) return;
  reset(); c.translate(X(cx),Y(cy+(mid-24)*K)); c.rotate(rad); c.scale(K*s,K*s);
  const rr=hole/(K*s), shape=(d,col)=>{ c.fillStyle=col; c.beginPath(); c.roundRect(-pw/2-d,-ph/2-d,pw+2*d,ph+2*d,pw/2+d); if(hole>0) c.arc(lx,ly,rr,0,7); c.fill('evenodd'); };
  if(p.world===1) shape(1.7*seg(t,1.95,2.2),BG);
  shape(0,T);
  c.fillStyle=BG; const shut=1-c01(e*5), r=2.73*Math.max(0,p.eye);
  if(r>0&&shut>0){ c.globalAlpha=shut; c.beginPath(); c.ellipse(lx,ly,r,r*p.lid,0,0,7); c.fill(); c.globalAlpha=1; }
  [[p.b1,12.97],[p.b2,17.2]].forEach(([q,y])=>{ if(q>0){ c.beginPath(); c.arc(lx*.45,(-p.h/2+y)*p.sy,1.22*q,0,7); c.fill(); } });
}
