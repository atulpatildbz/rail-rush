// Rail Rush • model space is Y up and +Z forward. UV origin is the first
// (top-left) canvas pixel. Independent patch seams keep hard edges crisp.
const {PI, sin, cos, sqrt, hypot, abs, max, min} = Math
const TAU = 2 * PI
const clamp = x => min(1,max(0,x))
const sides = [-1,1]
const white = 0xfffdf0, ink = 0x17213f, gold = 0xffc02d
class Mesh {
  vertices = []
  indices = []
  grid(cols,rows,vertex) {
    const start=this.vertices.length/11
    for(let j=0;j<=rows;j++) for(let i=0;i<=cols;i++) {
      const [x,y,z,nx,ny,nz,u,v,r=1,g=r,b=r]=vertex(i/cols,j/rows)
      this.vertices.push(x,y,z,nx,ny,nz,u,v,r,g,b)
      if(i && j) {
        const k=start+j*(cols+1)+i
        this.indices.push(k-cols-2,k-cols-1,k, k-cols-2,k,k-1)
      }
    }
    return this
  }
}
function lathe(profile,n) {
  const mesh=new Mesh()
  for(let i=1;i<profile.length;i++) {
    mesh.grid(n,1,(u,v)=>{
      const [r,y,nr,ny,t,g=1]=profile[i-1+v], a=TAU*u
      return [sin(a)*r,y,cos(a)*r,nr*sin(a),ny,nr*cos(a),u,t,g]
    })
  }
  return mesh
}
export function buildSphere(n=24,m=16) {
  return new Mesh().grid(n,m,(u,v)=>{
    const a=u*TAU,b=v*PI,x=sin(a)*sin(b),y=cos(b),z=cos(a)*sin(b)
    return [x,y,z,x,y,z,u,v,.94+.06*y]
  })
}
export function buildCapsule(n=14) {
  const profile=[]
  for(const s of sides) for(let i=0;i<=4;i++) {
    const t=(i-2+2*s)*PI/8
    profile.push([cos(t),sin(t)*.25+s*.25,cos(t),sin(t)*.25,.5-t/PI])
  }
  return lathe(profile,n)
}
export function buildCylinder(n=20) {
  const profile=[]
  for(const s of sides) {
    const ring=[[0,.5*s,0,s,0],[.93,.5*s,0,s,0],[1,.46*s,1,0,.04],[1,.01*s,1,0,.5]]
    profile.push(...(s>0?ring.reverse():ring))
  }
  return lathe(profile,n)
}
export function buildTorus(t=.2,n=28) {
  return new Mesh().grid(n,8,(u,v)=>{
    const a=u*TAU,b=v*TAU,r=1+t*cos(b)
    return [cos(a)*r,sin(a)*r,sin(b)*t,cos(a)*cos(b),sin(a)*cos(b),sin(b),u,v]
  })
}

// Cube patches with explicit bevel samples. Project a subdivided cube onto
// a smaller box plus a round shell. Longitudinal cuts follow the track bend.
export function buildBeveledBox(radius=.14,cuts=1) {
  const mesh=new Mesh(), inner=.5-radius
  function axis(n) {
    const a=radius?[-.5,-.5+radius*.45]:[]
    for(let i=0;i<=n;i++) a.push(inner*(2*i/n-1))
    if(radius) a.push(.5-radius*.45,.5)
    return a
  }
  const small=axis(1),long=axis(cuts)
  for(let face=0;face<3;face++) for(const side of sides) {
    const U=face===0?long:small,V=face===1?long:small
    mesh.grid(U.length-1,V.length-1,(u,v)=>{
      const x=U[Math.round(u*(U.length-1))],y=V[Math.round(v*(V.length-1))]
      const p=face===0?[.5*side,-y,x]:face===1?[x,.5*side,-y]:[x,-y,.5*side]
      const normal=p.map(a=>Math.sign(a)*max(0,abs(a)-inner))
      if(!radius) normal[face]=side
      const len=hypot(...normal)
      for(let i=0;i<3;i++) {
        p[i]+=normal[i]*(radius/len-1)
        normal[i]/=len
      }
      if(!radius) p[face]=.5*side
      return [...p,...normal,x+.5,y+.5]
    })
  }
  return mesh
}
export function buildSubdividedBox(cuts=8) {return buildBeveledBox(0,cuts)}
export function buildCoinMesh() {
  const mesh=new Mesh()
  for(const s of sides) {
    mesh.grid(32,1,(u,v)=>{
      const x=sin(TAU*u),y=cos(TAU*u)
      return [x*v,y*v,s*.14,0,0,s,.5+x*v*.5,.5-y*v*.5]
    })
    mesh.grid(32,1,(u,v)=>{
      const x=sin(TAU*u),y=cos(TAU*u)
      return [x*(1.04-.04*v),y*(1.04-.04*v),s*.14*v,x,y,s*.7*v,.05,.2,.98,.77,.33]
    })
  }
  return mesh
}
export function buildRampMesh() {
  const mesh=new Mesh().grid(1,24,(u,v)=>[u-.5,1-v,1-v,0,1,-1,u,4*v])
  for(const s of sides) mesh.grid(24,1,(u,v)=>[s*.5,u*v,u,s,0,0,u*5,v,.47,.42,.55])
  return mesh
}
function deck(style) {
  const mesh=new Mesh(),width=[1,.83,1.2,.9,1.1,1.23,.95,1.05][style]
  // Smooth kick tails, different sidecuts and raised fairings on each deck.
  mesh.grid(20,28,(u,v)=>{
    const a=TAU*u,z=2*v-1,q=abs(z),s=sin(a)
    const w=(1-(style%3)*.12*cos(z*4))*sqrt(max(0,1-q**6))
    const lift=(.6+style*.09)*q**4
    return [cos(a)*w*width*2.5,lift+s*.39,7*z,cos(a)*.32,s,-s*z*q*q*.38,u,v,.78+.22*s]
  })
  return mesh
}

export function createMeshes() {
  const shapes={
    ball:buildSphere(), small:buildSphere(12,8), dome:buildSphere(48,28),
    limb:buildCapsule(), tube:buildCylinder(), ring:buildTorus(), piping:buildTorus(.068),
    cube:buildSubdividedBox(1), block:buildBeveledBox(.12), puff:buildBeveledBox(.29),
    car:buildBeveledBox(.084,10), long:buildSubdividedBox(12),
    plane:new Mesh().grid(1,1,(u,v)=>[u-.5,.5-v,0,0,0,-1,u,v]),
    panel:new Mesh().grid(12,1,(u,v)=>[0,.5-v,u-.5,1,0,0,u,v]),
    floor:new Mesh().grid(1,12,(u,v)=>[u-.5,0,.5-v,0,1,0,u,v]),
    coin:buildCoinMesh(),ramp:buildRampMesh(),
    crown:lathe([[.93,0,.8,-.4,1],[1,.08,1,0,.95],[.977,.43,1,.2,.72],[.9,.65,.88,.5,.55],
      [.74,.83,.72,.7,.37],[.48,.96,.37,.94,.2],[.24,1.015,.18,1,.07],[0,1.03,0,1,0]],36),
    brim:new Mesh().grid(28,8,(u,v)=>{
      const a=u*TAU,r=v
      return [cos(a)*r,.18*cos(a)**2*r-.16*sin(a)*r,sin(a)*r,0,1,.16,u,v]
    }),
    beam:new Mesh().grid(18,1,(u,v)=>[cos(TAU*u)*(.1+v),sin(TAU*u)*(.1+v),-v,cos(TAU*u),sin(TAU*u),.15,u,v])
  }
  for(let i=0;i<8;i++) shapes['deck'+i]=deck(i)
  return shapes
}

// Painted materials are generated once, using a repeatable grain pattern.
export function createTextures() {
  const library={}
  let seed=37913
  const rand=()=>((seed=Math.imul(seed,1664525)+1013904223>>>0)/4294967296)
  let ctx
  function paint(name,n=512) {
    const canvas=library[name]=document.createElement('canvas')
    canvas.width=canvas.height=n
    ctx=canvas.getContext('2d',{alpha:false})
  }
  function gradient(top,bottom,...colors) {
    const g=ctx.createLinearGradient(0,top,0,bottom)
    colors.forEach((c,i)=>g.addColorStop(i/(colors.length-1),c))
    return g
  }
  function rect(x,y,w,h,c,r=0) {
    ctx.fillStyle=c
    if(!r) ctx.fillRect(x,y,w,h)
    else {ctx.beginPath();ctx.roundRect(x,y,w,h,r);ctx.fill()}
  }
  function circle(x,y,r,c) {
    ctx.fillStyle=c;ctx.beginPath();ctx.arc(x,y,r,0,TAU);ctx.fill()
  }
  function path(d,fill,stroke,w) {
    const p=new Path2D(d)
    if(fill) {ctx.fillStyle=fill;ctx.fill(p)}
    if(stroke) {ctx.lineWidth=w;ctx.strokeStyle=stroke;ctx.stroke(p)}
  }
  function star(x,y,r,fill,stroke,w) {
    let d=''
    for(let i=0;i<10;i++) {
      const a=i*PI/5,s=i%2?r*.48:r
      d+=(i?'L':'M')+(x+sin(a)*s)+' '+(y-cos(a)*s)
    }
    ctx.lineJoin='round'
    path(d+'Z',fill,stroke,w)
  }
  function noise(n,scale) {
    for(let i=0;i<n;i++) {
      const w=(.15+rand())*scale,x=rand()*512,y=rand()*512
      rect(x,y,w,w*.66,i%2?'#57293639':'#fff8cb55')
    }
  }
  paint('track')
  rect(0,0,512,512,'#dca370')
  noise(8700,5.5)
  for(const x of [0,512,122,390]) {
    const g=ctx.createLinearGradient(x-38,0,x+38,0)
    g.addColorStop(0,'#55222d00');g.addColorStop(.5,'#5322336a');g.addColorStop(1,'#55222d00')
    rect(x-38,0,76,512,g)
  }
  for(let y=32;y<512;y+=64) {
    rect(43,y-16,427,43,'#6235307a',5)
    rect(41,y-17,426,36,'#563336',3)
    rect(41,y-17,426,29,gradient(y-17,y+12,'#e3a865','#996049','#8e5141','#b27350'),3)
    for(let j=0;j<64;j++) rect(45+rand()*370,y-14+rand()*25,4+rand()*46,1+rand(),j%4?'#35223836':'#ffc57657')
    for(const x of [122,390]) {
      rect(x-27,y-15,54,32,'#443139',3)
      rect(x-24,y-14,48,27,'#786164',3)
      for(const k of sides) {
        circle(x+17*k,y,5,'#493846')
        circle(x+17*k,y-2,4,'#d5b790')
      }
    }
  }
  paint('lava',256)
  rect(0,0,256,256,gradient(0,256,'#ff9817','#fe6814','#ff9817'))
  for(let y=-1;y<=5;y++) for(let x=-1;x<=5;x++) {
    const u=x*51.2+25.6*(y&1),v=y*51.2
    path('M'+u+' '+v+'l25 -12 21 16 -9 27 -19 7 -19 -9Z','#a53b2f','#ffcc3a',4)
    circle(u+16,v+10,7,'#6a2940')
  }
  paint('brick')
  rect(0,0,512,512,'#ffca93')
  for(let y=0;y<512;y+=32) for(let i=-1;i<6;i++) {
    const x=i*102.4+(y%64?51.2:0)
    rect(x,y,100,30,'#9d443f',2)
    rect(x,y+2,100,28,['#d86149','#e27451','#cf5943','#e97e58','#dc6b50'][Math.floor(rand()*5)],2)
    rect(x+2,y+25,96,4,'#f7906555')
  }
  noise(2500,4)
  paint('facade')
  rect(0,0,512,512,gradient(0,512,'#fff7de','#ffe4c6'))
  for(let j=0;j<3;j++) {
    const y=170*j
    rect(0,y,512,11,'#b4a5a3');rect(0,y,512,5,'#fffff8')
    for(let i=0;i<4;i++) {
      const x=128*i+23
      rect(x-7,y+26,96,124,'#fffef7')
      rect(x,y+32,82,108,gradient(y+31,y+140,'#34466c','#5e83a6','#94cce1'))
      path('M'+x+' '+(y+89)+'l82 -32v28l-82 36z','#bee7ff38')
      rect(x+39,y+32,5,108,'#ffe7cf')
      rect(x,y+66,82,5,'#ffe7cf')
      rect(x-11,y+138,104,16,'#65506a99')
      rect(x-11,y+136,104,9,'#fff')
      if((i+j)%3===1) {
        rect(x-8,y+29,98,38,'#24284955')
        for(let t=0;t<7;t++) rect(x-8+t*14,y+23,14,25,t%2?'#ffffe7':'#fa534e',3)
      }
    }
  }
  paint('tower',256)
  rect(0,0,256,256,'#f0f9ff')
  for(let i=0;i<7;i++) for(let j=0;j<6;j++) {
    rect(i*36+7,j*43+6,24,31,gradient(j*43+6,j*43+36,'#5886ae','#aadffa'))
    rect(i*36+7,j*43+9,24,5,'#c8edff')
  }
  paint('roof')
  rect(0,0,512,512,'#b9c8d4')
  for(let i=0;i<512;i+=32) {
    rect(i,0,6,512,'#8295ae');rect(i+6,0,5,512,'#e4f7ff')
  }
  for(const y of [48,350]) {
    rect(140,y,232,118,'#5f7793',12);rect(140,y-7,232,119,'#ebf6fb',12)
    for(let i=0;i<8;i++) rect(156,y+6+i*12,200,8,'#7591a8',3)
  }
  function glass(x,y,w,h) {
    rect(x-3,y-3,w+6,h+8,'#dfedf6',9)
    rect(x,y,w,h,'#162b4b',8)
    rect(x+4,y+7,w-8,h-13,gradient(y,y+h,'#3774b7','#15315a','#237bc2'),6)
    path('M'+(x+5)+' '+(y+h*.67)+'l'+(w-10)+' '+(-h*.4)+'v'+(h*.17)+'l'+(10-w)+' '+(h*.4)+'Z','#a2f8ff44')
    rect(x+6,y+9,w-12,6,'#70cded99',3)
  }
  paint('side')
  rect(0,0,512,512,gradient(0,512,'#d0e8f3','#ffffff','#accbdd','#ffffff','#94afc4'))
  rect(0,71,512,192,'#2c5073')
  rect(0,268,512,20,'#00bbd4');rect(0,291,512,10,'#ff9328')
  for(let x=0;x<512;x+=64) {
    rect(x,0,2,512,'#42587640')
    for(const y of [35,317,495]) circle(x+10,y,2,'#7089a1')
  }
  for(const x of [7,93,179,265,351,437]) glass(x,87,69,155)
  // A wave and a flock of bright, angular paper swifts.
  for(let i=0;i<48;i++) circle(rand()*512,355+rand()*143,rand()*15,['#ff389a','#00b8e5','#ffbe28'][i%3])
  for(let i=0;i<3;i++) {
    ctx.save();ctx.translate(145*i-19,0)
    path('M0 465Q66 333 155 416L217 358 195 475 120 506 37 493Z',['#733bd6','#eb3c91','#02bac1'][i],'#183666',7)
    path('M21 461 96 333 88 400 171 365 57 483 89 427Z',['#29e4ff','#ffe746','#ff8753'][i],'white',5)
    ctx.restore()
  }
  for(const x of [86,344]) {
    rect(x-3,49,88,445,'#394862',5)
    rect(x,54,82,433,gradient(55,490,'#e9f3ff','#a0bdda','#f8ffff','#9ab1c4'),4)
    rect(x+39,54,4,433,'#4a5c79')
    for(const d of [5,46]) glass(x+d,91,31,149)
    rect(x,456,82,14,'#ffb619')
  }
  paint('front')
  rect(0,0,512,512,gradient(0,512,'#193451','#305789','#15324e'))
  glass(10,102,492,340)
  rect(53,13,406,75,'#0a1730',15)
  ctx.font='900 53px Arial';ctx.textAlign='center';ctx.fillStyle='#ffdb56';ctx.fillText('R  •  EXPRESS',256,70)
  path('M15 429L154 324m340 106L328 323',null,'#0f203e',11)
  rect(12,465,488,9,'#4382ab',4)
  paint('hazard',256)
  rect(0,0,256,256,gradient(0,256,'#fff','#fffce5','#d2caca'))
  for(let i=-2;i<5;i++) path('M'+i*128+' 0h64l-128 256h-64Z',gradient(0,256,'#ff493e','#f5192e','#b41a2c'))
  rect(0,0,256,9,'#fff7');rect(0,241,256,15,'#4f173e55')
  paint('ramp',256)
  rect(0,0,256,256,'#e6781b')
  for(let y=0;y<256;y+=32) rect(0,y,256,30,gradient(y,y+30,'#ffbd42','#fe9121','#fb8721'))
  path('M24 130 128 40 232 130V219L128 136 24 219Z','#fffb6b','#b65423',10)
  path('M24 130 128 40 232 130V161L128 85 24 161Z','#fffde3')
  for(const x of [0,239]) rect(x,0,17,256,'#2a446c')
  paint('gold',256)
  rect(0,0,256,256,'#ff9611')
  const sun=ctx.createRadialGradient(92,46,3,119,110,148)
  sun.addColorStop(0,'#ffffb9');sun.addColorStop(.45,'#ffed4a');sun.addColorStop(1,'#ffb208')
  circle(128,128,127,sun);circle(128,128,111,'#fff695');circle(128,125,106,'#cb6400')
  circle(128,130,101,gradient(30,226,'#ffa300','#ffca12','#ffdd31'))
  star(128,134,87,'#f58306','#d46800',8)
  star(128,124,86,sun,'#fffba3',6)
  return library
}

// The skyline and the light change together. The warm daylight palette is
// deliberately kept neutral on the playing surface for hazard contrast.
export const palettes=[
  {sky:0x128cef,horizon:0xc4f1ff,fill:0xfffffe,homes:[0xffb676,0xffdf93,0xff9072,0x80e1ed,0xffefe3],leaves:[0x69bf28,0xafe438,0x29aa5c],brick:0xffffff},
  {sky:0x452494,horizon:0xf5aeed,fill:0xb7b4ff,homes:[0xeb76ca,0x9e92fe,0x5ab7ff,0xeb9fff],leaves:[0x368cb3,0x5ccee0,0x3670af],brick:0xc196ff},
  {sky:0xf36141,horizon:0xffe09a,fill:0xffc2ab,homes:[0xf87950,0xffb339,0xb75755,0xbfc4c0],leaves:[0xfe773d,0xffb82c,0xdb5453],brick:0xffc89b},
  {sky:0x13b7bb,horizon:0xf2ffd3,fill:0xcdf6e8,homes:[0xffedb4,0x60bbb2,0x8bd19d,0x59dad8],leaves:[0x25995e,0xa3db2a,0x12ad7e],brick:0xe0f7b1},
  {sky:0x14359c,horizon:0x85eaff,fill:0x96c4ff,homes:[0x51accb,0x4893fd,0xb5d8fb,0x8e80ed],leaves:[0x397dc9,0x46cad3,0x5a73d8],brick:0x7bc8ff},
  {sky:0x8755c0,horizon:0xffc29d,fill:0xedccff,homes:[0xfba6ae,0xffc998,0xa891f3,0xcf9edb],leaves:[0xdc5c8b,0xff93ad,0x872d74],brick:0xffb4db}
]
const paint=[0xff6c19,0x16dfda,0xff3780,0xa258ff,0xb2ef23,0xffc323,0x327dff,0xf9f6ff]
const trains=[0x00bdc6,0xff602c,0xffb213,0x287cef]
function hash(n) {const x=sin(n*55.149+11.57)*43758.54;return x-Math.floor(x)}
function tools({draw,at}) {
  function part(mesh,p,x,y,z,w,h,d,color,mat,rx=0,ry=0,rz=0,tex='white',opacity=1,bend=true) {
    draw(mesh,at(p,x,y,z,rx,ry,rz,w,h,d),color,mat,tex,opacity,bend)
  }
  const box=(p,x,y,z,w,h,d,c,m='matte',rx=0,ry=0,rz=0,shape='block')=>part(shape,p,x,y,z,w,h,d,c,m,rx,ry,rz)
  const ball=(p,x,y,z,w,h,d,c,m='cloth',rx=0,ry=0,rz=0,shape='ball')=>part(shape,p,x,y,z,w,h,d,c,m,rx,ry,rz)
  const tube=(p,x,y,z,r,h,c,m='enamel',rx=0,rz=0)=>part('tube',p,x,y,z,r,h,r,c,m,rx,0,rz)
  const ring=(p,x,y,z,r,c,m='metal',rx=0,thin=false)=>part(thin?'piping':'ring',p,x,y,z,r,r,r,c,m,rx)
  function link(p,a,b,r,color,mat='cloth',shape='limb') {
    const dx=b[0]-a[0],dy=b[1]-a[1],dz=b[2]-a[2],len=hypot(dx,dy,dz)
    part(shape,p,(a[0]+b[0])/2,(a[1]+b[1])/2,(a[2]+b[2])/2,r,len+(shape==='limb'?r*1.7:0),r,
      color,mat,Math.atan2(hypot(dx,dz),dy),Math.atan2(dx,dz))
  }
  const shade=(p,x,y,z,w,d,a=.45)=>part('floor',p,x,y,z,w,1,d,0x311934,'shade',0,0,0,'white',a)
  const flash=(p,x,y,z,r,c,a=.8,style='glow',angle=0)=>part('plane',p,x,y,z,r,r,1,c,style,0,0,angle,'white',a)
  return {at,draw,part,box,ball,tube,ring,link,shade,flash}
}

function scenery(a,g,c,p) {
  const {at,part,box,ball,link,tube}=a
  const time=g.scene[7],city=g.state[36],lava=!c.menu&&g.state[37]===2
  const sky=at(null,...c.eye)
  part('dome',sky,0,0,0,1740,1740,1740,white,'sky',0,0,0,'white',1,false)
  for(let i=0;i<20;i++) {
    const theta=TAU*(i/20+.00065*time),r=870+90*hash(i)
    const cloud=at(sky,sin(theta)*r,65+hash(i+3)*276,cos(theta)*r,0,theta)
    for(let j=-2;j<=2;j++) {
      const size=(1.2-.24*abs(j))*(36+44*hash(i*7+j))
      part('small',cloud,j*53,size*.37,0,76,size,60,white,'cloud',0,0,0,'white',1,false)
    }
  }
  const start=c.home>0?-20:Math.floor((c.z-96)/20)
  const end=c.menu?5:Math.ceil((c.z+650)/20)
  for(let i=start;i<end;i++) {
    const z=i*20+10
    for(let lane=-1;lane<=1;lane++) {
      const x=lane*20
      part('floor',null,x,0,z,20,1,20,0xffffff,lava?'lamp':'rock',0,0,0,lava?'lava':'track')
      for(const s of sides) {
        const offset=x+5.23*s
        box(null,offset,.12,z,1.04,.24,20,0x584253,'rock',0,0,0,'long')
        box(null,offset,.31,z,.69,.23,20,0xb5bdc9,'metal',0,0,0,'long')
      }
    }
    if(lava) for(const x of [-10,10]) a.flash(null,x,1+sin(z+time*3),z,7,0xff9416,.64)
  }
  const first=Math.floor(start/3),last=Math.ceil(end/3)
  if(c.home>0) {
    // A distant city closes the open end of the depot.
    for(let i=-6;i<=6;i++) {
      const h=47+hash(i)*82
      const tower=at(null,39*i,0,-287+hash(15+i)*39,0,PI)
      box(tower,0,h/2,0,37,h,35,0x8ccfd4,'rock')
      for(let j=0;j<3;j++) part('plane',tower,0,h-17-j*34,-17.59,36,33,1,0x96d9f2,'rock',0,0,0,'tower')
      box(tower,0,h,0,29,8,26,0x93bfdc)
    }
  }
  for(let i=first;i<last;i++) {
    const z=i*60+30
    for(const s of sides) {
      const seed=i*4+s,phase=hash(seed),x=s*32
      // The side panel faces the track on both sides of the route.
      part('panel',null,x,6,z,1,12,60,p.brick,'rock',0,s===1?PI:0,0,'brick')
      box(null,s*31.8,12,z,2.5,1.2,60,0xffddb2,'matte',0,0,0,'long')
      box(null,s*31.7,.77,z,3.64,1.55,60,0xa47264,'rock',0,0,0,'long')
      box(null,x,6,z-29,2.8,13.4,2.8,0xe69365)
      box(null,s*84,3,z,102,6,60,0xc48b65,'rock',0,0,0,'long')
      box(null,s*43,8,z,17,9,60,0x376b62,'matte',0,0,0,'long')
      for(let j=0;j<6;j++) {
        const radius=3.6+hash(seed-j)*2.4
        ball(null,s*38,12,z+10*j-25,5,radius,7.4,p.leaves[j%3],'matte',0,0,0,'small')
      }
      // Rooftop water tanks, cornices, bays and setbacks break up the skyline.
      const storeys=1+Math.floor(hash(seed+20)*3),height=storeys*30
      const tint=p.homes[Math.floor(phase*p.homes.length)]
      const bx=s*(69+hash(seed+3)*28)
      if(i%4!==0 || c.menu) {
        box(null,bx,height/2,z,45,height,58,tint,'rock',0,0,0,'long')
        for(let k=0;k<storeys;k++) {
          part('panel',null,bx-s*22.58,15+k*30,z,1,30,57.9,tint,'rock',0,s===1?PI:0,0,'facade')
          part('plane',null,bx,15+k*30,z-29.1,44.8,30,1,tint,'rock',0,0,0,'facade')
          part('plane',null,bx,15+k*30,z+29.1,44.8,30,1,tint,'rock',0,PI,0,'facade')
        }
        box(null,bx,height,z,48,2.6,60,white,'matte',0,0,0,'long')
        box(null,bx,height+3,z,44,5,48,0x7f8ca8)
        if(phase>.57) {
          tube(null,bx,height+12,z,7,15,0xdb734a)
          tube(null,bx,height+19,z,8,2,0x2d6789)
        }
      }
      const far=92+hash(9*seed)*86
      const tower=city===0?0x9ecbe4:tint
      box(null,s*146,far/2,z,46,far,45,tower,'rock',0,0,0,'long')
      for(let floor=0;floor<3;floor++) {
        part('panel',null,s*122.84,far-18-36*floor,z,1,35,44.5,tower,'rock',0,s>0?PI:0,0,'tower')
        part('plane',null,s*146,far-18-36*floor,z-22.62,45,35,1,tower,'rock',0,0,0,'tower')
      }
      box(null,s*146,far,z,28,19,29,0x92aecb,'rock')
      if((i%2!==0 || phase>.32 || city===3) && abs(i%4)!==2) {
        const tz=z+15*s,ty=18+phase*14
        tube(null,s*39,ty/2,tz,1.86,ty,0x854931)
        for(let j=0;j<6;j++) {
          const radius=7+hash(seed+j)*5
          ball(null,s*(39+sin(j*2)*6),ty+(j%3)*4,tz+cos(j)*10,radius,radius*.95,radius,
            p.leaves[(j+1)%3],'matte',0,0,0,'small')
        }
      }
      if(i%4===2 || i%4===-2) {
        for(const offset of [-22,22]) box(null,s*32,19,z+offset,1.5,22,1.5,0x365477)
        box(null,s*38.65,29,z,17,2.5,56,0x207098,'matte',0,0,0,'long')
        box(null,s*30.11,27.8,z,1,1.7,56,gold,'matte',0,0,0,'long')
        box(null,s*33.65,27.39,z,2,.45,50,0xffef98,'lamp',0,0,0,'long')
      }
    }
  }
  for(let i=Math.floor((start*20-62)/148);i<=Math.ceil(end*20/148);i++) {
    const z=62+148*i
    if(c.menu&&z>0 || c.chase>.72&&z<c.z-14) continue
    if(!c.menu && c.eye[1]>44 && z<c.z+36) continue
    // Leave the full rooftop route open under the overhead equipment.
    let extension=0
    if(!c.menu) for(let j=0;j<g.count*12;j+=12) {
      if(g.kinds[j]!==0 || g.kinds[j+1]>2) continue
      const nose=g.objects[j+6]
      if(nose-24<z && z<nose+g.objects[j+9]+24) {extension=18;break}
    }
    const arch=at(null,0,extension,z)
    for(const s of sides) {
      box(arch,s*29.8,21-extension*.5,0,1.8,42+extension,2,0x305372)
      box(arch,s*29.8,13-extension,0,2.5,4,2.6,gold)
      link(arch,[s*30,30,0],[s*18,41,0],.8,0x437399,'metal','tube')
      for(const dz of sides) {
        const lamp=at(arch,24*s,33,dz*1.2,0,dz===1?PI:0)
        box(lamp,0,0,0,3.9,8.5,2.8,ink)
        for(const k of sides) {
          const color=k===s?(k<0?0x15ff91:0xff3a27):0x35485e
          tube(lamp,0,1.8*k,-1.62,1.22,.76,color,k===s?'lamp':'matte',PI/2)
          if(k===s) a.flash(lamp,0,1.8*k,-2.1,7,color,.45)
        }
      }
    }
    for(const k of sides) box(arch,0,41+1.55*k,0,62,.85,1.9,0x355c79)
    for(let j=-28;j<30;j+=4) box(arch,j,41,0,.64,5.1,1.1,0x5683a0,'matte',0,0,(j/4)%2?.87:-.87,'cube')
    for(const s of sides) {
      // Ceramic insulators support the suspended power lines.
      tube(arch,16*s,39,0,.54,3.6,0x405474)
      for(const j of [0,1,2]) tube(arch,16*s,37.67+j*.61,0,.97,.255,white)
    }
  }
}

function train(a,x,y,z,len,variant,moving=false,reverse=false) {
  const {at,part,box,tube,shade,flash}=a
  const tint=trains[variant%4],cars=Math.max(1,Math.round(len/56.25)),depth=len/cars
  const root=at(null,x,y,z,0,reverse?PI:0)
  for(let i=0;i<cars;i++) {
    const p=at(root,0,0,depth*(i+.5))
    shade(p,0,.48,0,24,depth*1.34,.69)
    box(p,0,4,0,14,5,depth-.4,ink,'matte',0,0,0,'car')
    box(p,0,15.4,0,16,24,depth-1,tint,'enamel',0,0,0,'car')
    box(p,0,26.4,0,15.5,3.2,depth-1.4,0xd7e3ed,'metal',0,0,0,'car')
    part('floor',p,0,28.05,0,13.4,1,depth-4,white,'metal',0,0,0,'roof')
    for(const s of sides) {
      for(const j of sides) tube(p,s*6.2,2.9,j*(depth*.32),2.66,1.7,0x344562,'metal',0,PI/2)
      part('panel',p,8.02*s,14.8,0,1,18.5,depth-6,white,'enamel',0,s<0?PI:0,0,'side')
      box(p,s*8,4.5,0,.36,.76,depth-5,0x354563,'metal',0,0,0,'long')
    }
    if(i) box(p,0,14,-depth*.5,13,22,2,0x384059)
  }
  for(const end of [0,len]) {
    const p=at(root,0,0,end,0,end===0?0:PI)
    box(p,0,18.3,1.3,15.35,14.4,2.22,ink,'glass',0,0,0,'puff')
    part('plane',p,0,18.5,.16,13.1,12.15,1,white,'glass',0,0,0,'front')
    box(p,0,10.95,.36,14.6,1.36,1.26,white,'enamel')
    box(p,0,5.6,.47,15.74,1.98,1.83,0x273550,'metal')
    box(p,0,3.4,-.4,5.6,2.1,2.3,0x35405c,'metal')
    for(const s of sides) {
      box(p,7.08*s,17,.331,.301,9.66,.254,tint,'enamel')
      box(p,4.47*s,25.47,.82,2.74,.57,1.209,0xffb93f,'lamp')
      box(p,5.41*s,6.05,-.53,3.79,.379,.17,0x528198,'metal')
    }
    for(let j=0;j<3;j++) box(p,0,7.45+j*.82,.26,5.5,.46,1.25,0x243650)
    for(const s of sides) {
      tube(p,5.42*s,8.3,.23,1.83,1.47,0x2d4067,'metal',PI/2)
      tube(p,5.42*s,8.3,-.55,1.28,.33,moving?0xffffbb:0xffe779,'lamp',PI/2)
      flash(p,5.42*s,8.3,-.82,moving?9:5,0xffcd50,moving?.94:.4)
      if(moving&&!end) part('beam',p,5.42*s,8.3,-.82,6.9,6.9,34,0xffefaf,'beam',-.16,0,0,'white',.24)
    }
  }
}

function obstacle(a,k,v,x,y,z,w,h,len) {
  const {at,part,ball,box,shade,tube}=a
  if(k<2) { train(a,x,y,z,len,v,k===1);return }
  if(k===2) {
    part('ramp',null,x,y+.14,z,w,h,len,white,'matte',0,0,0,'ramp')
    for(const s of sides) box(null,x+s*(w/2-.28),h/2,z+len/2,.83,.68,hypot(h,len),gold,'metal',-Math.atan2(h,len),0,0,'long')
    return
  }
  const p=at(null,x,0,z+len/2)
  shade(p,0,.48,0,w*1.6,len+6,.54)
  if(k===6) {
    for(let i=0;i<8;i++) ball(p,sin(2.4*i)*w*.29,h*(.36+.21*(i%2)),cos(i)*1.48,w*.26,h*.46,3,[0x51b532,0x9edb21,0x25a955][i%3],'matte',0,0,0,'small')
    return
  }
  if(k===7||k===8) {
    if(k===8) {
      const n=Math.ceil(len/40)
      for(let i=0;i<n;i++) {
        const q=at(p,0,h*.5,len*((i+.5)/n-.5))
        box(q,0,0,0,w,h,len/n,0x374461,'rock',0,0,0,'long')
        const side=x<0?1:-1
        part('panel',q,side*w*.51,0,0,1,h,len/n,0x787998,'rock',0,side<0?PI:0,0,'brick')
        box(q,side*w*.55,6,0,.51,1.26,len/n*.78,0xffcb5b,'lamp',0,0,0,'long')
      }
      return
    }
    box(p,0,y+h*.5,0,w,h,len,0x75829b)
    for(const f of [.08,.92]) box(p,0,y+h*f,0,w+.6,3,len+.7,0x455572)
    part('plane',p,0,y+h*.32,-len*.51,w,7,1,white,'matte',0,0,0,'hazard')
    return
  }
  if(k===9) {y=0;h=16}
  for(const s of sides) {
    box(p,s*(w/2-1),.68,0,2.84,1.35,5.2,ink)
    box(p,s*(w/2-1),.5*(h+y),0,1.72,h+y,len,0xf18d19)
    tube(p,s*(w/2-1),y+h+.22,0,.93,1.54,gold,'lamp')
    a.flash(p,s*(w/2-1),y+h+.33,-1.18,5.3,0xffad19,.74)
  }
  const base=k===3?2.6:y
  box(p,0,(h+y+base)/2,0,w,h+y-base,len,ink)
  const sign=k===9?'?':k===4?'↓':k===5?'×':'↑'
  const span=(h+y-base-.7)/(k===5?3:1)
  for(let i=0;i<(k===5?3:1);i++) part('plane',p,0,base+.35+span*(i+.5),-len*.5-.04,w-.63,span-.13,1,white,'matte',0,0,0,'hazard')
  part('plane',p,0,(h+y+base)/2,-len*.5-.1,5.85,5.85,1,white,'enamel',0,0,0,sign)
}

const outfits=[
  // jacket, secondary, denim, skin, hair, accent
  [0xff7220,0x0dbecf,0x29417d,0xbf663d,0x321d38,0xffdd3c],
  [0x18d5db,0xff356e,0x2b3164,0xf69f6b,0x2e2046,0xffef67],
  [0xff3e87,0x6239cc,0x353472,0x874433,0x201a3a,0x82ffdf],
  [0x9850ff,0x76ed7c,0x223361,0xe9925d,0x42294c,0xffdb61],
  [0xa6ee24,0x172f60,0x384676,0x9a5031,0x312339,0xff7257],
  [0xffbb1f,0xff4657,0x40367a,0xffb985,0xab453b,0x38d9ef],
  [0x266dff,0xff9923,0x293356,0xa95b39,0x1a2143,0x5df5d0],
  [0xf9fbff,0x5543ec,0x263558,0xc17854,0x272042,0xff4f9c]
]
function runnerHead(a,p,id,time) {
  const {at,ball,box,link,tube,part}=a
  const [jacket,second,denim,skin,hair,accent]=outfits[id]
  ball(p,0,.34,-.34,2.44,2.18,2.2,hair)
  ball(p,0,0,.18,2.26,2.14,2.12,skin)
  ball(p,0,-.63,.49,2.05,1.51,1.82,skin)
  const blink=abs(time%4.6-2.25)<.055
  for(const s of sides) {
    ball(p,2.21*s,-.31,.23,.47,.63,.43,skin)
    ball(p,2.37*s,-.34,.5,.22,.36,.18,0xa45037)
    for(let i=0;i<4;i++) ball(p,s*(1.98+.15*sin(i)),.4+.22*sin(i*3),1.12-.77*i,.62,.72,.68,hair)
    if(blink) {
      link(p,[s*.48,-.12,2.31],[s*1.28,-.065,2.023],.111,hair)
    } else {
      const eye=at(p,.883*s,-.12,2.071,0,.35*s,-s*.045)
      ball(eye,0,0,0,.583,.787,.246,0x4b2536)
      ball(eye,0,-.04,.034,.558,.73,.248,white,'enamel')
      ball(eye,-s*.069,-.065,.238,.371,.548,.133,0x653122)
      ball(eye,-s*.07,.015,.279,.334,.473,.115,0x1a1731,'glass')
      ball(eye,-.16,.223,.396,.128,.155,.048,white,'lamp')
      ball(eye,.075,-.176,.391,.063,.073,.023,0xffe6b5,'lamp')
    }
    link(p,[s*.475,.75,2.135],[s*1.13,.883,1.915],.137,hair)
    link(p,[s*1.13,.883,1.915],[s*1.401,.745,1.734],.11,hair)
    for(let j=0;j<3;j++) ball(p,s*(1.21+j*.198),-.87+(j%2)*.14,1.92-j*.155,.062,.061,.05,0x793625)
    // Teal studio headphones and inset gold hubs.
    const phones=at(p,2.36*s,-.32,-.084,0,s*PI/2)
    tube(phones,0,0,0,.906,.54,ink,'matte',PI/2)
    tube(phones,0,0,.26,.764,.48,second,'enamel',PI/2)
    tube(phones,0,0,.53,.478,.073,accent,'enamel',PI/2)
    box(phones,0,0,.588,.18,.57,.06,ink,'matte',0,0,-.5)
  }
  ball(p,0,-.614,2.29,.314,.229,.209,skin)
  const smile=at(p,.04,-1.146,2.077,.28,0,.147)
  ball(smile,0,0,0,.712,.368,.136,0x5b2030)
  for(const s of sides) link(smile,[.532*s,.063,.014],[.728*s,.185,-.07],.098,0x632439)
  ball(smile,0,.118,.092,.643,.162,.088,white)
  ball(smile,.025,-.163,.081,.351,.106,.075,0xff6873)
  // Snapback cap. The crown and curved brim are separate continuous surfaces.
  const cap=at(p,0,1.06,-.08,-.10,-.17,-.11)
  for(let j=-2;j<=2;j++) ball(cap,j*.64,-.07+.08*cos(j),1.94-j*j*.086,.567,.471,.5,hair)
  part('crown',cap,0,0,0,2.66,2.08,2.61,jacket,'cloth')
  tube(cap,0,.096,0,2.697,.34,second,'cloth')
  for(const s of sides) {
    part('brim',cap,0,.038+s*.091,-2.37,2.34,1,1.62,s>0?second:ink,'cloth')
    ball(cap,2.22*s,.92,.87,.09,.103,.09,ink)
  }
  ball(cap,0,2.15,0,.26,.135,.26,accent,'enamel')
  box(cap,0,.324,2.554,2,.61,.332,denim,'cloth',0,0,0,'puff')
  for(let i=-2;i<=2;i++) ball(cap,i*.326,.326,2.745,.077,.077,.044,accent)
  const emblem=at(cap,0,.829,-2.538,-.302)
  tube(emblem,0,0,0,.721,.267,ink,'cloth',PI/2)
  for(const s of sides) box(emblem,.18*s,.034,-.188,.24,.73,.115,accent,'enamel',0,0,s*.41)
}

function shoe(a,p,jacket,second,boost) {
  const {box,ball,link}=a
  const c=boost?0x6dfb28:jacket
  const q=boost?a.at(p,0,.25,0,0,0,0,1.34,1.26,1.46):p
  box(q,0,-.52,.28,1.72,.59,2.89,white,'enamel',0,0,0,'puff')
  box(q,0,-.789,.28,1.65,.194,2.765,boost?0x34ff87:ink,boost?'lamp':'matte',0,0,0,'puff')
  ball(q,0,-.131,.44,.835,.637,1.297,c,'cloth')
  box(q,0,.131,-.159,1.49,1.16,1.526,c,'cloth',0,0,0,'puff')
  box(q,0,.396,-.22,1.52,.384,1.48,second,'cloth',0,0,0,'puff')
  for(let j=0;j<3;j++) link(q,[-.38,.644-.109*j,.459+.365*j],[.38,.644-.109*j,.459+.365*j],.082,white)
  for(const s of sides) link(q,[s*.79,.15,-.382],[s*.806,-.158,.619],.115,white)
  box(q,0,.122,-.995,.64,.69,.165,white)
  if(boost) for(let i=0;i<3;i++) a.ring(q,0,-.85-i*.165,.27,.54,i%2?0xffe332:0x79ff39,'lamp',PI/2)
}

function jetpack(a,p,time,active) {
  const {at,tube,ball,ring,box,flash,part}=a
  box(p,0,0,0,3.6,2.87,1.35,ink)
  for(const s of sides) {
    const tank=at(p,1.28*s,0,-.56,0,0,-.153*s),color=s>0?0x00eaff:0xff5231
    tube(tank,0,0,0,.904,3.24,color)
    ball(tank,0,1.49,0,.89,.89,.89,0xffc827,'metal')
    tube(tank,0,-1.82,0,.79,1.04,ink,'metal')
    for(const k of sides) ring(tank,0,k*1.245,0,.877,white,'metal',PI/2,true)
    tube(tank,0,-2.33,0,.67,.42,color,'lamp')
    if(!active) continue
    const rainbow=[0xff375f,0xff922b,0xffec2f,0x54ff94,0x22cefb,0xad65ff]
    for(let j=0;j<10;j++) {
      const k=(j+time*20)%10, r=1.24-k*.091,paint=rainbow[(j+(s>0?3:0))%6]
      const x=sin(j*6.71)*k*.062,y=-2.42-k*.43,z=-k*.98
      ball(tank,x,y,z,r,r*1.36,r,paint,'lamp',0,0,0,'small')
      flash(tank,x,y,z,4.5*r,paint,.31)
    }
    part('floor',tank,0,-3,-5,2,1,11,color,'trail',-.31,0,0,'white',.65)
  }
}

function board(a,p,id,time) {
  const {at,draw,part,ring,box,flash}=a
  const c=paint[(id+1)%8],trim=paint[(id+5)%8]
  const deck='deck'+id
  draw(deck,p,ink,'metal')
  draw(deck,at(p,0,.19,0,0,0,0,1.016,.93,1.008),c,'lamp')
  draw(deck,at(p,0,.39,0,0,0,0,.938,.95,.98),id%2?trim:0x22639f,'enamel')
  for(const s of sides) {
    ring(p,0,-.232,s*3.14,1.405,c,'lamp',PI/2)
    box(p,.685*s,.804,0,.38,.089,6.53,c,'lamp')
    if(id===5||id===3) box(p,s*2.37,.249,-2.7,1.44,.42,5.15,trim,'enamel',-.18,-s*.33)
    part('floor',p,1.16*s,.12,-10.4,2,1,15,c,'trail',0,0,0,'white',.8)
    flash(p,1.16*s,.12,-5,5+sin(time*27),c,.78)
  }
}

function player(a,g,c) {
  const {at,box,ball,tube,ring,link,shade,flash}=a
  const f=g.scene,u=g.state,home=c.home,time=f[7],id=u[17],state=c.menu?0:u[16]
  const [jacket,second,jeans,skin,,accent]=outfits[id]
  const x=c.menu?0:f[8],y=c.menu?0:f[9],z=c.z,ground=c.menu?0:f[12]
  const flying=state===6, pogo=state===7,ride=!c.menu&&f[21]>0&&!flying&&!pogo
  const boost=!c.menu&&f[23]>0, dead=state===8
  const rolling=state===5,roll=rolling?f[14]:0, tuck=rolling?min(1,sin(roll*PI)*3):0
  const jumping=state>=2&&state<=4||pogo
  const stride=state===1&&!ride?1-home:0, phase=f[13]*2
  const pump=sin(phase)*stride
  const bob=.084*sin(time*4.19)*home+(.18-.23*cos(2*phase))*stride
  const lean=c.menu?0:f[15],surf=ride?1-tuck:0
  const root=at(null,x,y+.44,z,0,0,-lean*.235)
  if(y-ground<52) shade(null,x,ground+.54,z,10+home*2,7.7,.56-clamp((y-ground)/42)*.37)
  const hover=ride?1.5+.26*sin(time*5):0
  if(ride) board(a,at(root,0,hover-.74,0,0,-.1,-lean*.15),u[18],time)
  if(pogo) {
    tube(root,0,-1,0,.47,9,0xff5966);tube(root,0,-5,0,.33,3,ink)
    for(let j=0;j<6;j++) ring(root,0,-2.5-.41*j,0,.74,gold,'metal',PI/2)
    box(root,0,.15,0,4.57,.41,1.29,0x4effd3)
  }
  // As the spine folds, shift the pivot away from the hips and toward
  // the chest. The hat clears the playing surface through the inversion.
  const lift=4.19-.32*home+bob+hover+(boost?.47:0)-surf*.94
    -tuck*(.952+1.07*cos(roll*TAU))-(dead?2.1:0)
  const hip=at(root,0,lift,-tuck*1.38*sin(roll*TAU),roll*TAU,.61*home+surf*1.244,dead?-.43:0,
    1-tuck*.32,1-tuck*.43,1-tuck*.32)
  const upper=at(hip,0,0,0,.218*stride+.51*tuck+.49*flying+.17*surf+(dead?.75:0),-.168*pump-.296*surf,.05*home-.11*lean)
  // Jacket layered over the hood and a ribbed waistband.
  ball(hip,0,.09,0,1.588,1.076,1.11,jeans)
  ball(upper,0,1.964,0,1.826,2.196,1.27,jacket)
  box(upper,0,1.53,0,3.35,2.87,2.25,jacket,'cloth',0,0,0,'puff')
  box(upper,0,.324,0,3.35,.49,2.19,second,'cloth',0,0,0,'puff')
  box(upper,0,1.65,1.247,.153,2.57,.12,ink)
  box(upper,0,2.55,1.36,.261,.461,.14,accent,'metal')
  ball(upper,0,3.23,-.71,2.267,1.16,1.502,second)
  ball(upper,0,3.26,.14,1.91,.784,1.426,second)
  for(const s of sides) {
    link(upper,[s*.643,3.46,1.22],[s*.698,2.137,1.217],.083,white)
    ball(upper,s*.698,2.112,1.217,.132,.161,.132,accent)
    link(upper,[1.434*s,3.38,.581],[1.434*s,1.246,.944],.231,ink)
    box(upper,s*1.433,1.86,.989,.48,.331,.21,accent)
  }
  const pack=at(upper,0,1.89,-1.398)
  if(flying) jetpack(a,pack,time,true)
  else {
    box(pack,0,0,0,3.08,3.25,1.681,ink,'cloth',0,0,0,'puff')
    box(pack,0,0,-.19,2.86,2.984,1.672,second,'cloth',0,0,0,'puff')
    box(pack,0,-.349,-1.076,2.386,1.98,.596,jeans,'cloth',0,0,0,'puff')
    box(pack,0,.372,-1.414,2.131,.154,.127,white)
    box(pack,0,-.508,-1.436,.972,.316,.183,accent,'enamel',0,0,.162)
    for(const s of sides) {
      box(pack,.155*s,-.508+s*.303,-1.43,.341,.951,.171,accent,'enamel',0,0,-.65)
      const can=at(pack,1.644*s,-.12,-.374,0,0,-.105*s)
      tube(can,0,0,0,.489,1.935,white,'metal')
      tube(can,0,-.14,0,.502,1.259,s===1?0xff436d:accent)
      tube(can,0,1.086,0,.415,.393,0xa5b9dc,'metal')
      tube(can,0,1.365,0,.245,.25,ink)
    }
  }
  const neck=at(upper,0,5.51-.71*tuck,.398+.96*tuck,-.12*stride+.48*tuck-.235*flying,
    -.456*home-.76*surf+.106*pump,-.057*home+.048*pump)
  runnerHead(a,neck,id,time)
  for(const s of sides) {
    const swing=pump*s,bend=jumping?(s===1?1:.41):0
    const thigh=at(hip,1.007*s,0,0,-.18-.796*swing-bend-.39*surf-1.74*tuck+.387*flying,.135*s*home,.156*s*(home+surf))
    const knee=at(thigh,0,-1.747,0,.271+.81*max(0,-cos(phase)*s)*stride+bend+.82*surf+1.763*tuck+.5*flying)
    link(thigh,[0,0,0],[0,-1.81,0],.81,jeans)
    box(thigh,s*.677,-1.097,0,.34,1.07,1.062,0x465790,'cloth',0,0,0,'puff')
    link(knee,[0,0,0],[0,-1.465,0],.681,jeans)
    tube(knee,0,-1.16,0,.73,.493,0x5877ae,'cloth')
    const ankle=at(knee,0,-1.526,0,-.1-.394*surf-.155*home+.168*swing,-.143*surf+.15*home*s)
    shoe(a,ankle,jacket,second,boost)
    if(boost) flash(ankle,0,-.52,-.4,4.79,0x68ff23,.47)
    // A greeting on the title screen blends directly into arm swing.
    const wave=home*(.4+.12*sin(time*4.19))*s
    if(s<0 && home>.001) {
      const shoulder=[-1.66,2.873,0]
      const elbow=[-2.24-1.12*home,1.226+.63*home,.28+.17*home]
      const wrist=[-2.35+home*(-1.79+.22*sin(5*time)),.02+3.521*home,.83+.17*home]
      link(upper,shoulder,elbow,.715,jacket)
      link(upper,elbow,wrist,.608,second)
      const hand=at(upper,...wrist,0,-.55,-.25+home*(.6+.23*sin(time*5)))
      tube(hand,0,-.2,0,.624,.523,ink,'cloth')
      ball(hand,0,.443,0,.643,.796,.502,skin)
      ball(hand,.563,.41,.174,.28,.463,.304,skin)
      for(let j=-1;j<=1;j++) link(hand,[j*.368,.687,0],[j*.451,.89+(.73-.18*abs(j))*home,.08],.223,skin)
      continue
    }
    const arm=at(upper,s*1.708,2.923,0,.874*swing+.34*stride-.64*tuck-.23*home+.446*flying,
      0,s*(.257+.15*home+.837*surf+1.06*flying+.52*jumping)+wave*.36)
    const elbow=at(arm,0,-1.704,0,-1.19*stride-.93*tuck-.563*home-.44*jumping+.24*surf,0,-s*.2)
    link(arm,[0,0,0],[0,-1.632,0],.723,jacket)
    tube(arm,0,-1.026,0,.728,.296,accent,'cloth')
    link(elbow,[0,0,0],[0,-1.405,0],.619,second)
    tube(elbow,0,-1.246,0,.649,.43,ink,'cloth')
    ball(elbow,0,-1.846,.049,.624,.721,.644,skin)
    ball(elbow,-s*.417,-1.767,.38,.254,.365,.285,skin)
  }
  if(!c.menu&&f[26]>0) ball(root,0,6,0,7.68,8.54,7.68,0x45faff,'bubble')
  if(!c.menu&&f[24]>0) for(const s of sides) ring(root,0,4+s,0,5.4+.7*sin(time*7),0xff3955,'glow',PI/2,true)
}

function chaseTeam(a,g,c) {
  const {at,box,link,ball,shade,tube,ring}=a,f=g.scene
  if(!c.menu&&!g.state[34]) return
  const home=c.home,step=sin(f[13]*2+1.1)*(1-home),t=f[7]
  const x=c.menu?0:f[30],y=c.menu?0:f[31]
  const z=c.menu?-19:g.state[16]===8?f[10]-8:f[32]-9*home
  const width=1-.594*c.narrow*home
  const navy=0x23417b,blue=0x3866ad,head=0xffa064
  const size=1-home*(.06+.146*c.narrow)
  const inspector=at(null,x+home*11.55*width-(1-home)*6.67,y+.42,z,.146*(1-home),-.19*home,.058*step,size,size,size)
  shade(inspector,0,.11,0,12,8)
  const chest=at(inspector,0,4.99+abs(step)*.326+.12*home*sin(3*t),0)
  ball(chest,0,2,0,3.15,3.861,2.515,blue)
  ball(chest,0,-.058,0,2.87,1.961,2.199,navy)
  box(chest,0,.319,0,5.91,.85,4.641,ink,'cloth',0,0,0,'puff')
  box(chest,0,.28,2.38,1.146,.941,.315,gold,'metal')
  box(chest,0,3.214,2.325,.727,2.26,.385,navy)
  tube(chest,-1.389,3.21,2.088,.607,.317,gold,'metal',PI/2)
  ball(chest,-1.389,3.21,2.288,.243,.248,.068,white)
  for(const s of sides) {
    box(chest,1.59*s,4.747,.4,1.78,.295,1.589,navy,'cloth',0,0,-s*.36)
    box(chest,1.823*s,4.794,.55,.368,.24,1.414,gold,'metal',0,0,-s*.36)
    box(chest,.85*s,4.344,1.839,1.62,.451,.719,navy,'cloth',0,0,.534*s)
    box(chest,1.38*s,1.881,2.16,1.46,.189,.41,navy,'cloth',0,.298*s)
  }
  const face=at(chest,0,6.783,.398,-.047,home*.117)
  ball(face,0,0,0,2.396,2.591,2.168,head)
  ball(face,0,-.828,.197,2.49,1.747,2.119,head)
  ball(face,0,1.979,0,2.928,1.551,2.695,navy)
  tube(face,0,1.519,0,2.961,.744,ink)
  tube(face,0,1.697,0,2.986,.195,gold)
  ball(face,0,1.142,1.989,2.479,.241,1.94,ink,'enamel',.135)
  tube(face,0,2.198,2.641,.569,.194,gold,'metal',PI/2)
  for(const s of sides) {
    ball(face,s*2.32,-.142,0,.43,.626,.53,head)
    ball(face,s*.827,.143,2.017,.605,.723,.277,white)
    ball(face,s*.693,.082,2.249,.259,.396,.132,ink)
    ball(face,s*.622,.228,2.379,.082,.107,.069,white)
    link(face,[s*.334,.621,2.35],[s*1.344,.887,1.85],.196,ink)
    ball(face,s*.721,-.971,2.21,.999,.403,.406,0x482132,'cloth',0,s*.239,-s*.218)
    const leg=at(chest,s*1.331,-.708,0,-s*step*.83)
    link(leg,[0,0,0],[0,-3.41,-.44],1.09,navy)
    box(leg,0,-3.698,.329,2.12,1.603,3.348,ink,'enamel',0,0,0,'puff')
    const arm=at(chest,2.71*s,3.5,0,s*step,0,s*.263)
    link(arm,[0,0,0],[0,-2.6,0],1.04,blue)
    link(arm,[0,-2.6,0],[0,-3.68,1.65],.834,navy)
    ball(arm,0,-3.98,1.777,.928,1.075,1.05,head)
    if(s===1) {
      tube(arm,0,-3.895,2.155,.498,4.011,ink,'metal',PI/2)
      tube(arm,0,-3.895,4.196,.903,1.339,navy,'metal',PI/2)
      tube(arm,0,-3.895,4.923,.693,.177,0xffea84,'lamp',PI/2)
    }
  }
  ball(face,0,-.434,2.331,.88,.651,.722,0xf58650)

  const brown=0xb25b2f,cream=0xfff3cf
  const puppyScale=1.13-.238*c.narrow*home
  const pup=at(null,x+5.1-home*(17.03-4.82*c.narrow),y+.43,z+4.6+home*7,0,.488*home,0,puppyScale,puppyScale,puppyScale)
  shade(pup,0,.08,0,7,8)
  const dog=at(pup,0,2.472+.42*abs(step),0,.135*step)
  ball(dog,0,0,0,1.866,1.825,2.971,cream)
  ball(dog,-.915,.447,-.92,1.234,1.395,1.709,brown)
  link(dog,[0,.92,-2.042],[.797*sin(t*12),2.021,-3.575],.356,brown)
  tube(dog,0,.26,1.859,1.88,.782,0xff283a,'enamel',PI/2)
  ring(dog,0,-.951,2.097,.398,gold)
  const muzzle=at(dog,0,1.42,2.68,.122,0,-.086*home)
  ball(muzzle,0,0,0,2.12,1.83,1.628,cream)
  ball(muzzle,-.903,.291,.796,1.002,1.24,.761,brown)
  ball(muzzle,0,-1.038,1.377,1.027,.504,.421,ink)
  ball(muzzle,0,-1.492,1.664,.45,.602,.264,0xff5981)
  for(const s of sides) {
    ball(muzzle,1.816*s,.904,0,.797,1.249,.58,brown,'cloth',.335,0,.6*s+step*.38)
    ball(muzzle,.829*s,.224,1.499,.429,.538,.187,ink,'glass')
    ball(muzzle,.829*s-.13,.438,1.681,.121,.138,.063,white,'lamp')
    ball(muzzle,.63*s,-.594,1.57,.836,.731,.646,cream)
    for(const k of sides) {
      const leg=at(dog,s*1.017,-.603,k*1.401,k*s*step*.97)
      link(leg,[0,0,0],[0,-1.318,0],.566,s===k?brown:cream)
      ball(leg,0,-1.421,.132,.729,.538,.876,cream)
    }
  }
  ball(muzzle,0,-.338,2.111,.746,.484,.38,ink,'glass')
}

function collectible(a,k,v,x,y,z,time,sky) {
  const {at,draw,box,part,link,tube,ring,shade,flash}=a
  const spin=time*3.38+z*.015
  const p=at(null,x,y+.21*sin(spin),z,0,k===0?1.03*sin(spin):.48*sin(spin),0)
  if(!sky) shade(null,x,y>=33&&y<37?28.18:.48,z,6,4,.295)
  if(k===0) {
    draw('coin',at(p,0,0,0,0,0,0,2.378,2.378,3.09),0xffffff,'money','gold')
    flash(null,x,y,z,8.23,0xffb624,.26)
    const sparkle=clamp(6*cos(spin*1.67)-5)
    if(sparkle) flash(null,x+1.55,y+1.7,z-.686,3.67,white,sparkle,'spark',spin)
    return
  }
  const goldLight=0xffdd31
  flash(null,x,y,z,17,0xffcf25,.59)
  for(const s of sides) flash(null,x+cos(spin)*4.25*s,y+sin(spin)*4.25*s,z,5,white,.93,'spark',spin)
  if(k===1) {
    const key=at(p,0,0,0,0,0,-.667)
    ring(key,0,1.75,0,1.66,0x22faff)
    box(key,0,-1.925,0,1.079,4.74,1.039,0x23eaff,'enamel')
    for(const j of [-1.8,-3.52]) box(key,.68,j,0,2.091,.768,.991,0x3ffbff,'enamel')
  } else if(k===2) {
    for(const s of sides) {
      tube(p,2.038*s,.28,0,1.012,5.41,0xff2741)
      tube(p,2.038*s,2.492,0,1.054,1.549,0xc2e9ff,'metal')
    }
    link(p,[-1.91,-2.155,0],[1.91,-2.155,0],1.187,0xff2543)
  } else if(k===4) {
    for(const s of sides) shoe(a,at(p,s*1.541,0,0,0,PI+s*.32,.266*s,1.28,1.78,1.38),gold,ink,true)
  } else if(k===5) jetpack(a,at(p,0,0,0,0,0,0,1.57,1.57,1.57),time,false)
  else if(k===6) {
    tube(p,0,0,0,.64,9,gold)
    for(const j of [-1.774,3.58]) box(p,0,j,0,4.864,.856,1.183,0x2eeffd)
    for(let j=0;j<4;j++) ring(p,0,-2.3-j*.55,0,.81,0xff4c42,'metal',PI/2)
  } else if(k===8) {
    a.ball(p,0,0,0,4.524,4.524,4.524,0x36faff,'bubble')
    ring(p,0,0,0,3.511,0x56deff)
  } else {
    const label=k===3?'2×':k===10?String.fromCharCode(v):k===11?'+T':'?'
    box(p,0,0,0,6.83,6.83,4,k===9?0xb044ff:goldLight,'enamel')
    part('plane',p,0,0,-2.04,5.31,5.31,1,white,'lamp',0,0,0,label)
  }
}

let drawing
export function drawScene(api,g,c,palette) {
  if(drawing?.api!==api) drawing={api,...tools(api)}
  const a=drawing,f=g.objects,u=g.kinds,h=g.scene
  scenery(a,g,c,palette)
  if(c.home>.003) {
    train(a,-20,0,-38-90*c.chase,112.5,0,false,true)
    train(a,20,0,-57-90*c.chase,112.5,1,false,true)
  }
  if(!c.menu) for(let j=0;j<g.count*12;j+=12) {
    const category=u[j],kind=u[j+1],v=u[j+2],x=f[j+4],y=f[j+5],z=f[j+6],w=f[j+7],height=f[j+8],depth=f[j+9]
    if(z>c.z+600 || z+depth<c.eye[2]-10) continue
    if(category===0) {
      // Drop cleared gates before the camera passes through the crossbar.
      if(z+depth<c.z-4 && (kind>2 || abs(x-h[8])<9)) continue
      obstacle(a,kind,v,x,y,z,w,height,depth)
    } else if(category===3) {
      a.flash(null,x,y,z,w*4.2,u[j+11],f[j+10],'spark',z+h[7]*4)
    } else if(z>c.z-9) collectible(a,kind,v,x,y,z,h[7],u[j+3]&2)
  }
  chaseTeam(a,g,c)
  player(a,g,c)
}
