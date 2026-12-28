// Rail Rush • hand-shaped profiles, surface painting, rigs and set dressing.
// The model library is built once. The frame functions at the end only place
// instances, using Blood's clock and scene snapshot for all gameplay motion.
import * as THREE from './vendor/three.module.js'

const {PI,sin,cos,abs,max,min,sqrt,hypot,floor,atan2}=Math
const TAU=2*PI, sides=[-1,1], white=0xfff9ea, ink=0x172444, gold=0xffbc21
const clamp=x=>max(0,min(1,x))
const mix=(x,y,t)=>x+(y-x)*t
const hash=n=>{const x=sin(n*55.149+11.57)*43758.54;return x-floor(x)}
const vec=(x,y,z)=>new THREE.Vector3(x,y,z)

export const palettes=[
  {sky:0x0074ec,haze:0x99e1ff,fill:0xbde8ff,sun:0xffebbc,shadow:0x3f5999,intensity:2.98,
    homes:[0xffab72,0xffd38e,0xf6845d,0x6ed5d3,0xffedcb],leaves:[0x097a66,0x38b44f,0xbdd92f],brick:0xfff5de},
  {sky:0x432384,haze:0xf49bcf,fill:0xb5b7ff,sun:0xffbbd9,shadow:0x7166c2,intensity:1.8,
    homes:[0xeb76ca,0x9e92fe,0x5ab7ff,0xeb9fff],leaves:[0x284684,0x368cb3,0x5ccee0],brick:0xb885ff},
  {sky:0xec5a34,haze:0xffd486,fill:0xffc2ab,sun:0xffd287,shadow:0x785380,intensity:2.22,
    homes:[0xf87950,0xffb339,0xb75755,0xbfc4c0],leaves:[0x9a3552,0xfe673d,0xffb82c],brick:0xffb67d},
  {sky:0x13a8b5,haze:0xe7ffca,fill:0xcdf6e8,sun:0xfff3b1,shadow:0x366573,intensity:2.45,
    homes:[0xffedb4,0x60bbb2,0x8bd19d,0x59dad8],leaves:[0x065652,0x16ab66,0xbbdf35],brick:0xc7f9ab},
  {sky:0x092685,haze:0x76c0fb,fill:0x8299ef,sun:0x9dd8ff,shadow:0x4459af,intensity:1.66,
    homes:[0x51accb,0x4893fd,0xb5d8fb,0x8e80ed],leaves:[0x1c3980,0x397dc9,0x58d4de],brick:0x78a1ff},
  {sky:0x7844ae,haze:0xffbc9b,fill:0xd0b6ff,sun:0xffc193,shadow:0x8a65a7,intensity:2.07,
    homes:[0xfba6ae,0xffc998,0xa891f3,0xcf9edb],leaves:[0x683580,0xdc5c8b,0xff93ad],brick:0xffb4db}
]
const paint=[0xff6519,0x0de5d7,0xff3472,0x9752ff,0xb2ef23,0xffc323,0x327dff,0xf9f6ff]
const trains=[
  [0x07bcca,0x0c6086,0xffbc23],[0xff6225,0xb72f35,0xffce40],
  [0xffbc14,0xca4927,0x1977d8],[0x4473fb,0x382778,0x61efff],
  [0xef1936,0x981535,0xffb81a]
]
const outfits=[
  // Windbreaker, hood and cap trim, pants, skin, hair, piping
  [0xff621c,0x02cad3,0x293d75,0xe68b52,0x341c33,0xffcf2b],
  [0x18d5db,0xff356e,0x2b3164,0xf69f6b,0x2e2046,0xffef67],
  [0xff3e87,0x6239cc,0x353472,0x985136,0x201a3a,0x82ffdf],
  [0x9850ff,0x76ed7c,0x223361,0xe9925d,0x42294c,0xffdb61],
  [0xa6ee24,0x172f60,0x384676,0x9a5031,0x312339,0xff7257],
  [0xffbb1f,0xff4657,0x40367a,0xffb985,0xab453b,0x38d9ef],
  [0x266dff,0xff9923,0x293356,0xa95b39,0x1a2143,0x5df5d0],
  [0xf9fbff,0x5543ec,0x263558,0xc17854,0x272042,0xff4f9c]
]

// A continuous cross-section mesh with a welded lighting seam and split UVs.
// Section rows are [height, half-width, half-depth, depth offset, x offset,
// baked occlusion]. An exponent below one flattens the sides of a section.
function loft(rows,n=24,power=1,deform) {
  const pos=[],uv=[],rgb=[],index=[]
  const curve=x=>Math.sign(x)*abs(x)**power
  for(let j=0;j<rows.length;j++) {
    const [height,w,d=w,z=0,x=0,ao=1]=rows[j]
    for(let i=0;i<=n;i++) {
      const u=i/n,v=j/(rows.length-1),a=(u-.5)*TAU
      const point=[x+w*curve(sin(a)),height,z+d*curve(cos(a)),ao]
      deform?.(point,a,v,j)
      pos.push(...point.slice(0,3))
      uv.push(u,v)
      rgb.push(point[3],point[3],point[3])
      if(i&&j) {
        const k=j*(n+1)+i
        index.push(k-n-2,k-n-1,k,k-n-2,k,k-1)
      }
    }
  }
  // Close exposed ends with independent normals. Flat caps must not pull
  // the side normals inward (notably the inspector's hat and shoe tread).
  for(const end of [0,rows.length-1]) {
    if(!rows[end][1]) continue
    const start=pos.length/3,center=[0,0,0]
    for(let i=0;i<n;i++) {
      const k=(end*(n+1)+i)*3
      for(let j=0;j<3;j++) {pos.push(pos[k+j]);center[j]+=pos[k+j]/n}
      uv.push(.5+.49*sin(TAU*i/n),.5+.49*cos(TAU*i/n))
      rgb.push(.89,.89,.89)
      const next=start+(i+1)%n
      if(end===0) index.push(start+n,next,start+i)
      else index.push(start+n,start+i,next)
    }
    pos.push(...center);rgb.push(.91,.91,.91);uv.push(.5,.5)
  }
  const geo=new THREE.BufferGeometry()
  geo.setAttribute('position',new THREE.Float32BufferAttribute(pos,3))
  geo.setAttribute('uv',new THREE.Float32BufferAttribute(uv,2))
  geo.setAttribute('color',new THREE.Float32BufferAttribute(rgb,3))
  geo.setIndex(index)
  geo.computeVertexNormals()
  const normal=geo.attributes.normal
  for(let j=0;j<rows.length;j++) {
    const i=j*(n+1)
    const v=vec().fromBufferAttribute(normal,i).add(vec().fromBufferAttribute(normal,i+n)).normalize()
    normal.setXYZ(i,v.x,v.y,v.z)
    normal.setXYZ(i+n,v.x,v.y,v.z)
  }
  return geo
}

// Taper the tube along a spline, including the last few millimetres of a
// lock of hair, a dog's tail or a twig.
function stroke(nodes,radii,steps=12,sides=8) {
  const path=new THREE.CatmullRomCurve3(nodes.map(p=>vec(...p)))
  const tube=new THREE.TubeGeometry(path,steps,1,sides,false)
  const {position,normal}=tube.attributes
  for(let i=0;i<=steps;i++) {
    const t=i/steps,k=t*(radii.length-1),j=min(floor(k),radii.length-2)
    const r=mix(radii[j],radii[j+1],k-j),center=path.getPointAt(t)
    for(let a=0;a<=sides;a++) {
      const b=i*(sides+1)+a
      const v=vec().fromBufferAttribute(normal,b).multiplyScalar(r).add(center)
      position.setXYZ(b,v.x,v.y,v.z)
    }
  }
  return tube
}
function bevel(radius=.16,steps=1) {
  const geo=new THREE.BoxGeometry(1,1,1,3,3,steps+2)
  const {position,normal,uv}=geo.attributes
  for(let i=0;i<position.count;i++) {
    const v=vec().fromBufferAttribute(position,i)
    const face=vec().fromBufferAttribute(normal,i)
    const core=.5-radius
    for(const key of ['x','y','z']) {
      if(abs(v[key])<.499) v[key]*=core*2*(key==='z'?(steps+2)/steps:3)
    }
    const c=v.clone().clampScalar(-core,core)
    const n=v.sub(c).normalize()
    c.addScaledVector(n,radius)
    position.setXYZ(i,c.x,c.y,c.z)
    normal.setXYZ(i,n.x,n.y,n.z)
    uv.setXY(i,.5+(face.x?-face.x*c.z:face.z?face.z*c.x:c.x),.5+(face.y?-face.y*c.z:c.y))
  }
  return geo
}

function organic(type) {
  const geo=new THREE.IcosahedronGeometry(1,type==='cloud'?2:1)
  const {position,normal}=geo.attributes,colors=[]
  for(let i=0;i<position.count;i++) {
    const x=position.getX(i),y=position.getY(i),z=position.getZ(i)
    const radius=1+(type==='cloud'?.34:1)*(.12*sin(5*x+3*z)*cos(4*y-2*z)+.061*sin(9*z+6*y+5*x))
    const bottom=type==='cloud'?.43:.74
    position.setXYZ(i,x*radius,y*radius*(y<0?bottom:1),z*radius)
    normal.setXYZ(i,x,y,z)
    const a=clamp(.63+.43*y+.1*sin(5*x+6*z))
    colors.push(.26+.8*a,.48+.53*a,.64+.22*a)
  }
  geo.setAttribute('color',new THREE.Float32BufferAttribute(colors,3))
  return geo
}
// Eight folded blades share a stem. These sprays break up the outline of
// the larger painted clumps without alpha cutouts or transparent sorting.
function sprig() {
  const vertices=[],rgb=[],indices=[]
  for(let j=0;j<8;j++) {
    const a=2.399*j,len=.72+.68*hash(j+5),w=.17+.19*hash(j)
    const y=.35+.77*hash(j+11),base=vertices.length/3
    for(const [reach,across,lift,light] of [[0,0,0,.37],[.48,-1,.65,.75],[.53,0,.94,1],[.49,1,.65,.8],[1,0,1,1.12]]) {
      vertices.push(len*reach*cos(a)-w*across*sin(a),lift*y,len*reach*sin(a)+w*across*cos(a))
      rgb.push(light*.7,light*.77,light*.54)
    }
    for(const [i,k,l] of [[0,1,2],[0,2,3],[1,4,2],[2,4,3]]) {
      indices.push(base+i,base+k,base+l,base+l,base+k,base+i)
    }
  }
  const geo=new THREE.BufferGeometry()
  geo.setAttribute('position',new THREE.Float32BufferAttribute(vertices,3))
  geo.setAttribute('color',new THREE.Float32BufferAttribute(rgb,3))
  const up=Array.from({length:vertices.length/3},()=>[0,1,0]).flat()
  geo.setAttribute('normal',new THREE.Float32BufferAttribute(up,3))
  geo.setIndex(indices)
  return geo
}
function deck(style) {
  const rows=[],width=[1,.83,1.18,.94,1.04,1.19,.95,1.07][style]
  for(let j=0;j<=28;j++) {
    const z=j/14-1,w=2.34*width*(1-.085*(style%3)*cos(5*z))*sqrt(max(0,1-z**8))
    rows.push([7*z,w,.39,-(.65+.09*style)*z**4])
  }
  return loft(rows,24,.67,p=>{p[2]-=.035*p[0]**2}).rotateX(PI/2)
}
function ramp() {
  // Triangular prism with shared slope and 24 longitudinal bend stations.
  const geo=new THREE.BoxGeometry(1,1,1,1,1,24)
  const {position,uv}=geo.attributes
  for(let i=0;i<position.count;i++) {
    const t=position.getZ(i)+.5
    position.setY(i,(position.getY(i)+.5)*t)
    position.setZ(i,t)
    uv.setXY(i,.5-position.getX(i),4*t)
  }
  geo.computeVertexNormals()
  return geo
}

function sculptures() {
  const g={
    box:new THREE.BoxGeometry(),round:bevel(),pad:bevel(.31),long:new THREE.BoxGeometry(1,1,1,1,1,10),
    tie:bevel(.095),car:bevel(.074,12),cab:bevel(.21),
    oval:new THREE.SphereGeometry(1,20,12),dot:new THREE.SphereGeometry(1,10,7),
    tube:new THREE.CylinderGeometry(1,1,1,16),ring:new THREE.TorusGeometry(1,.155,8,32),
    piping:new THREE.TorusGeometry(1,.049,6,32),
    plane:new THREE.PlaneGeometry().rotateY(PI),
    panel:new THREE.PlaneGeometry(1,1,12,1).rotateY(PI/2),
    floor:new THREE.PlaneGeometry(1,1,1,12).rotateX(-PI/2).rotateY(PI),
    ramp:ramp(),coin:new THREE.CylinderGeometry(1,1,.32,48).rotateX(PI/2),
    leaf:organic('leaf'),sprig:sprig(),cloud:organic('cloud'),
    trunk:stroke([[0,0,0],[-.47,7,.2],[.9,17,-.14],[-.35,24,2]],[2.55,1.64,1.29,.42],10,9),
    branch:stroke([[0,0,0],[.7,3,1],[4.8,6,2],[8.1,12,1]],[1.38,1.13,.71,.23],7,7),
    wire:stroke([[0,0,0],[0,-2.85,37],[0,-4,74],[0,-2.85,111],[0,0,148]],[.115,.115],18,5),
    // The shallow arch of the cap visor lifts at the centre and curves down
    // on the outer edges. Profiles use local units relative to the joint.
    visor:loft([[-.12,1.16,.72],[-.09,1.67,1.18],[.02,1.72,1.22],[.1,1.63,1.15],[.13,1.14,.7],[.14,0,0]],32,.8,
      p=>{p[1]-=.122*p[0]**2-.12*p[2]}),
    crown:loft([[0,1.65,1.62],[.1,1.89,1.83],[.38,1.93,1.87],[.84,1.81,1.78],[1.16,1.58,1.53],[1.44,1.1,1.12],[1.59,.55,.57],[1.63,0,0]],
      48,1,(p,a,v)=>{const seam=1-.012*(.5+.5*cos(6*a))**9;p[0]*=seam;p[2]*=seam;p[3]=1-8*(1-seam)-.22*(1-v)**4}),
    face:loft([[-1.56,.09,.11,.52],[-1.49,.59,.68,.5],[-1.32,.95,.99,.37],[-1.1,1.29,1.24,.24],
      [-.74,1.51,1.41,.14],[-.44,1.61,1.47,.08],[0,1.65,1.51],[.5,1.61,1.53,0,0,.98],
      [1,1.48,1.39,0,0,.84],[1.38,1.06,1.06],[1.57,.44,.52],[1.62,0,0]],40,.92),
    brow:stroke([[-.52,.01,0],[-.26,.135,.038],[.08,.156,.028],[.4,.08,-.025],[.53,-.015,-.065]],[.05,.131,.13,.074,.004],12,8),
    lock:stroke([[0,0,0],[.04,.38,.16],[.47,.67,.19],[.93,.77,-.1],[1.4,.64,-.28]],[.19,.445,.387,.244,.005],14,10),
    curl:stroke([[0,0,0],[.05,-.29,.31],[-.16,-.59,.46],[-.53,-.76,.43]],[.22,.36,.28,.008],12,9),
    smile:stroke([[-.58,.045,-.12],[-.37,-.02,-.025],[0,-.068,.017],[.37,.01,-.014],[.57,.115,-.11]],[.03,.082,.092,.08,.028]),
    hoodie:loft([[-.13,1.15,.81,0,0,.61],[.08,1.54,1],[.51,1.58,1.11],[.72,1.72,1.21],
      [1.32,1.64,1.14,0,0,.83],[1.94,1.48,1.06,-.02],[2.78,1.51,1.16],[3.42,1.79,1.17],
      [3.8,1.91,1.08,0,0,.91],[4.13,1.55,.9,0,0,.8],[4.29,.78,.79,0,0,.67]],24,.89,
      (p,a,v)=>{p[1]+=(.1*sin(2*a+1)+.046*cos(6*a))*sin(PI*v);p[3]*=.955+.045*cos(8*a+v*6)}),
    waistband:loft([[-.03,1.315,.97],[.04,1.639,1.143],[.42,1.656,1.16],[.51,1.549,1.093]],24,.89),
    belt:loft([[-.132,2.642,2.186,.094],[-.067,2.927,2.357,.112],[.748,2.958,2.384,.137],[.809,2.817,2.26,.149]],28,.85),
    hood:loft([[-.68,.4,.47,-1.14],[-.51,1.35,.81,-.85],[.04,1.92,1.31,-.45],[.51,1.83,1.52,-.33],
      [.77,1.54,1.4,-.29],[.83,1.26,1.2,-.21],[.42,.96,.94,0,0,.54]],32,1,(p,a)=>{p[1]+=.26*cos(a)+.11*sin(a*3)}),
    sleeve:loft([[-2.32,.36,.36],[-2.2,.62,.6],[-1.91,.695,.68],[-1.68,.61,.6,.06,0,.79],[-1.48,.67,.64],
      [-.74,.76,.71],[-.21,.741,.72],[.13,.66,.65],[.45,.42,.4],[.53,.1,.11]],20),
    cuff:loft([[-1.97,.41,.4],[-1.68,.49,.47],[-1.49,.48,.48,0,0,.68],[-1.28,.63,.59],[-.91,.65,.63],
      [-.77,.55,.56,.03,0,.79],[-.56,.66,.62],[-.24,.64,.67],[.09,.57,.58],[.4,.24,.25]],18),
    palm:loft([[-.69,.12,.16],[-.59,.37,.28],[-.4,.46,.34],[-.04,.438,.34],[.22,.32,.29],[.31,.29,.27]],16,.79),
    thigh:loft([[-2.94,.51,.59,.095],[-2.62,.66,.68,.09],[-2.28,.71,.69,.055],[-1.83,.75,.73],
      [-1.15,.815,.83],[0,.888,.92],[.43,.72,.76],[.62,.39,.46]],18,.89),
    shin:loft([[-2.56,.51,.52],[-2.28,.52,.57],[-2.12,.63,.68],[-1.96,.51,.55,0,0,.74],[-1.72,.64,.68],
      [-1.19,.665,.68,-.11],[-.77,.6,.62,-.09,0,.9],[-.44,.65,.68],[0,.695,.7],[.28,.57,.63],[.43,.29,.35]],18,.88),
    sole:loft([[-.819,0,0,.38],[-.81,.68,1.42,.38],[-.74,.862,1.61,.419],[-.44,.91,1.62,.42],[-.32,.85,1.54,.42],[-.31,.1,.12,.43]],
      26,.71,p=>{p[1]+=.14*max(0,p[2]-.97)**2;p[0]*=1+.075*p[2]}),
    boot:loft([[-.44,.86,1.52,.41],[-.24,.86,1.53,.43],[.06,.824,1.42,.36],[.27,.763,1.13,.1],
      [.45,.73,.88,-.06],[.77,.75,.8,-.15],[.94,.67,.73,-.14],[.97,.56,.6,-.15]],24,.83),
    satchel:loft([[-1.72,1,.54],[-1.64,1.35,.78],[-1.42,1.52,.86],[.84,1.47,.9],[1.34,1.32,.79],
      [1.57,1.08,.58],[1.68,.31,.31]],24,.67),
    // Tailored uniform and the second face use different jaw and brow lines.
    coat:loft([[-.65,1.92,1.6],[-.19,2.58,2.09],[.72,2.78,2.21,.12],[1.27,2.92,2.35,.17],
      [2.16,2.83,2.17,.15],[3.64,2.47,1.87],[4.12,2.59,1.73],[4.6,2.14,1.33],[4.88,1.11,1.16]],28,.85),
    jaw:loft([[-2.13,.26,.49,.44],[-1.96,1.24,1.13,.48],[-1.55,1.77,1.55,.31],[-.86,1.995,1.81,.21],
      [-.31,2.078,1.87,.14],[.32,1.91,1.83,.02],[1.13,1.95,1.78],[1.77,1.58,1.47],[2,.44,.44]],32,.91),
    moustache:stroke([[0,0,0],[.31,.04,.07],[.75,-.03,.04],[1.213,-.148,-.16],[1.62,-.028,-.45],[1.8,.195,-.54]],[.18,.41,.4,.29,.141,.012],16,10),
    peak:loft([[-.21,2,.19],[0,2.14,1.97],[.465,2.25,2.08],[.9,2.56,2.35,.16],[1.15,2.42,2.21,.17],[1.24,.7,.72,.2]],
      32,.92,(p,a,v)=>{p[1]+=.173*p[2]*v}),
    // A dog's back is a horizontal loft: broad sternum, waist then haunches.
    hound:loft([[-3,.42,.53],[-2.6,1.06,1.04],[-2.08,1.23,1.24],[-1.23,1.08,1.09],[-.5,1.07,1.1],
      [.43,1.32,1.39,.15],[1.47,1.49,1.62,.14],[2.15,1.3,1.4,-.19],[2.66,.94,.99,-.26],[2.91,.3,.4]],24).rotateX(PI/2),
    houndFace:loft([[-1.43,.49,.64,.34],[-1.2,1.15,1.17,.21],[-.58,1.54,1.39,.12],[.05,1.59,1.44],
      [.8,1.49,1.28],[1.22,1.12,1.09],[1.45,.62,.62],[1.55,.11,.16]],24,.87),
    ear:loft([[-1.44,.13,.11,.06],[-1.31,.41,.23,.04],[-.97,.58,.31,.05],[-.46,.71,.41],[.04,.77,.49],
      [.41,.66,.42],[.63,.4,.24],[.65,.19,.16]],18,.88,(p,a,v)=>{p[2]+=.19*sin(6*v)}),
    tail:stroke([[0,0,0],[-.06,.26,-.89],[.1,.913,-1.46],[.14,1.65,-1.54],[.1,1.96,-1.21]],[.39,.33,.29,.23,.008]),
    pawLeg:loft([[-1.55,.26,.3],[-1.16,.34,.36,-.11],[-.74,.46,.45],[-.27,.59,.59],[.18,.52,.52],[.52,.27,.23]],14)
  }
  for(let i=0;i<8;i++) g['board'+i]=deck(i)
  return g
}

// The relief maps are derived from the same painted marks as the albedo.
// Downsampling the height field before finite differences keeps subpixel
// grains from sparkling in motion. Wrap the differences at tile boundaries.
function surface(canvas,relief) {
  const map=new THREE.CanvasTexture(canvas)
  map.colorSpace=THREE.SRGBColorSpace
  map.wrapS=map.wrapT=THREE.RepeatWrapping
  map.anisotropy=4
  if(!relief) return {map}
  const n=min(canvas.width,512), count=n*n,mask=n-1
  const tile=document.createElement('canvas')
  tile.width=tile.height=n
  const ctx=tile.getContext('2d',{willReadFrequently:true})
  ctx.drawImage(canvas,0,0,n,n)
  const src=ctx.getImageData(0,0,n,n).data
  const level=new Uint8Array(count),norm=new Uint8Array(count*4),rough=new Uint8Array(count*4)
  for(let i=0;i<count;i++) level[i]=(src[i*4]+2*src[i*4+1]+src[i*4+2])>>2
  for(let y=0;y<n;y++) for(let x=0;x<n;x++) {
    const i=y*n+x,b=i*4
    const dx=(level[y*n+((x-1)&mask)]-level[y*n+((x+1)&mask)])*relief/255
    const dy=(level[((y+1)&mask)*n+x]-level[((y-1)&mask)*n+x])*relief/255
    const d=127/sqrt(1+dx*dx+dy*dy)
    norm[b]=128+d*dx
    norm[b+1]=128+d*dy
    norm[b+2]=128+d
    norm[b+3]=rough[b+3]=255
    rough[b+1]=255-.31*level[i]
  }
  function data(bytes) {
    const tex=new THREE.DataTexture(bytes,n,n)
    tex.wrapS=tex.wrapT=THREE.RepeatWrapping
    tex.minFilter=THREE.LinearMipmapLinearFilter
    tex.magFilter=THREE.LinearFilter
    tex.generateMipmaps=tex.flipY=tex.needsUpdate=true
    return tex
  }
  return {map,normalMap:data(norm),roughnessMap:data(rough)}
}

function paintSurface(name) {
  let seed=79369
  const rand=()=>((seed=Math.imul(seed,1664525)+1013904223>>>0)/4294967296)
  const pick=list=>list[floor(rand()*list.length)]
  const canvas=document.createElement('canvas')
  const small=['coin','ramp','hazard','leaf','bark','lava','canvas','awning','fur']
  const n=canvas.width=canvas.height=small.includes(name)||name.startsWith('sign')?512:1024
  const c=canvas.getContext('2d',{alpha:false})
  // The artboard is 512 units square, independently of texture resolution.
  c.scale(n/512,n/512)
  c.lineJoin=c.lineCap='round'
  const rect=(x,y,w,h,fill,r=0)=>{
    c.fillStyle=fill
    if(!r) c.fillRect(x,y,w,h)
    else {c.beginPath();c.roundRect(x,y,w,h,r);c.fill()}
  }
  function path(d,fill,stroke,width=1) {
    const p=new Path2D(d)
    if(fill) {c.fillStyle=fill;c.fill(p)}
    if(stroke) {c.strokeStyle=stroke;c.lineWidth=width;c.stroke(p)}
  }
  function ellipse(x,y,w,h,fill,tilt=0) {
    c.fillStyle=fill;c.beginPath();c.ellipse(x,y,w,h,tilt,0,TAU);c.fill()
  }
  const circle=(x,y,r,col)=>ellipse(x,y,r,r,col)
  function grad(y,height,...colors) {
    const g=c.createLinearGradient(0,y,0,y+height)
    colors.forEach((k,i)=>g.addColorStop(i/(colors.length-1),k))
    return g
  }
  function label(text,x,y,size,col,w=480,stroke=null,l=1) {
    c.font='1000 '+size+'px "Arial Black",Arial,sans-serif'
    c.textAlign='center'
    if(stroke) {c.strokeStyle=stroke;c.lineWidth=l;c.strokeText(text,x,y,w)}
    c.fillStyle=col
    c.fillText(text,x,y,w)
  }
  function grain(count,size,ratio=1) {
    for(let i=0;i<count;i++) {
      const w=(.1+rand())*size
      rect(rand()*512,rand()*512,w,w*ratio,i%2?'#63284426':'#fff1ac38')
    }
  }
  function bolt(x,y,r) {
    circle(x,y+1,r+1,'#1f204465');circle(x,y,r,'#3f4b62')
    circle(x,y-.4,r*.7,'#92a7b3');circle(x-.27*r,y-.45*r,r*.3,'#fffcd8')
  }
  function star(x,y,r,fill,stroke,w) {
    let d=''
    for(let i=0;i<10;i++) {
      const a=i*PI/5,s=i%2?r*.51:r
      d+=(i?'L':'M')+(x+sin(a)*s)+' '+(y-cos(a)*s)
    }
    path(d+'Z',fill,stroke,w)
  }
  function glass(x,y,w,h) {
    rect(x-3,y-3,w+6,h+7,'#dbebeb',9)
    rect(x,y,w,h,'#12203b',8)
    rect(x+3,y+6,w-6,h-10,grad(y+6,h-10,'#102442','#20659b','#4aa8ca','#15427b','#101c40'),7)
    c.save()
    c.beginPath();c.roundRect(x+4,y+6,w-8,h-12,6);c.clip()
    for(let i=0;i<10;i++) {
      const height=h*(.14+rand()*.27)
      rect(x+i*w*.1,y+h-height,w*.11,height,'#142b5b58')
    }
    path('M'+x+' '+(y+h*.61)+'l'+w+' '+(-h*.43)+'v'+(h*.147)+'l'+(-w)+' '+(h*.43)+'Z','#b2ebff5e')
    path('M'+x+' '+(y+h*.82)+'l'+w+' '+(-h*.43),null,'#b9f6ff44',2)
    rect(x+4,y+8,w-8,4,'#84c2deaa')
    c.restore()
  }
  let relief=.65
  if(name==='bed') {
    rect(0,0,512,512,'#9a6052')
    // Chunky stones with a dark lower facet, a granular fill and a sun edge.
    for(let pass=0;pass<2;pass++) for(let i=0;i<3100;i++) {
      const x=rand()*512,y=rand()*512,w=2+rand()*(pass?5:13),h=w*(.48+rand()*.7)
      c.save();c.translate(x,y);c.rotate(rand()*PI)
      c.scale(w,h)
      const rock='M-.94-.48L-.31-.91 .56-.76 1-.07 .51.68 -.13.92 -1.11.24Z'
      path(rock,pick(['#b57a5f','#dba276','#c08a6a','#e6b989','#886257','#ae7764','#c09478']),'#764654',.13)
      path('M-.94-.48L-.31-.91 .56-.76 .27-.48 -.51-.12Z','#fff6be52')
      path('M1-.07L.51.68 -.13.92 -1.11.24 .37.42Z','#632f3b3d')
      c.restore()
    }
    for(const [x,w,alpha] of [[0,31,'#753b4166'],[512,31,'#753b4166'],[122,38,'#3a213597'],[390,38,'#3a213597'],[256,74,'#52253353']]) {
      const g=c.createLinearGradient(x-w,0,x+w,0)
      g.addColorStop(0,'#50233500');g.addColorStop(.5,alpha);g.addColorStop(1,'#50233500')
      rect(x-w,0,w*2,512,g)
    }
    for(let j=0;j<6;j++) {
      const y=(j+.5)*512/6
      rect(39,y-28,434,66,grad(y-28,66,'#421b2c00','#3b2035b5','#36182ad6','#36182a00'),9)
    }
    grain(2600,3)
    relief=1.27
  } else if(name==='wood') {
    rect(0,0,512,512,grad(0,512,'#87503a','#dd9656','#ac5f39','#b8744e','#9b583d','#5e3542'))
    for(let i=0;i<410;i++) {
      const x=rand()*512-91,y=rand()*512,z=x+rand()*245
      path('M'+x+' '+y+'Q'+(x+56)+' '+(y+rand()*22-11)+' '+z+' '+(y+rand()*13),null,
        i%3?'#58273446':'#ffce825c',.8+rand()*5)
    }
    for(let i=0;i<12;i++) {
      const x=rand()*512,y=rand()*512
      for(let j=0;j<5;j++) ellipse(x,y,14-j*2,29-j*5,j%2?'#edb27155':'#56233855')
    }
    for(const x of [92,420]) {
      rect(x-31,-1,62,514,'#3b223b8f')
      rect(x-26,16,52,475,'#392e41',8)
      rect(x-24,29,48,416,grad(29,416,'#bb9c7a','#534252','#856965','#422b38'),6)
      for(const s of sides) {c.save();c.translate(x+s*17,260);c.scale(1,9);bolt(0,0,6);c.restore()}
    }
    grain(400,4,.42)
    relief=1.34
  } else if(name==='brick') {
    rect(0,0,512,512,'#edac76')
    for(let y=0;y<512;y+=51.2) for(let i=-1;i<6;i++) {
      const x=i*102.4+(Math.round(y/51.2)%2?51.2:0)
      rect(x,y,100.7,47.7,'#89423d',2)
      rect(x+.5,y+3,100,45.4,pick(['#d86042','#dd704b','#c75743','#f18151','#e6714e','#df6541']),2)
      rect(x+4,y+5,91,3,'#ffd18e7a',2)
      for(let j=0;j<10;j++) rect(x+rand()*83,y+rand()*44,3+rand()*14,rand()*5,'#ffcf8940')
      if(i%2) path('M'+(x+5)+' '+(y+46)+'l65 -6 22 4v4h-90Z','#5c21332d')
    }
    grain(4200,2.6)
    rect(0,0,512,512,grad(0,512,'#57213d70','#68253600','#f5995200','#59313b61'))
    relief=1.22
  } else if(name==='facade'||name==='tower') {
    const tower=name==='tower'
    rect(0,0,512,512,grad(0,512,'#c29290','#fff5dc','#fffce8','#ddcab7'))
    grain(5000,3)
    const cols=tower?7:4,rows=tower?6:3
    for(let j=0;j<rows;j++) {
      const y=j*512/rows
      if(!tower) {rect(0,y,512,14,'#936878');rect(0,y,512,7,'#fffcee')}
      for(let i=0;i<cols;i++) {
        const x=i*512/cols
        c.save();c.translate(x,y);c.scale(4/cols,3/rows)
        rect(12,25,102,130,'#ad7b77')
        rect(15,21,101,125,'#fff9e9')
        rect(21,29,89,110,grad(29,110,'#192949','#3a6488','#65add1','#275680'))
        path('M22 81L109 46V74L22 112ZM22 121L109 82V89L22 128Z','#c0eeff47')
        rect(21,29,89,13,'#1c1d346a')
        if(rand()<.6) {
          const blinds=2+floor(rand()*7)
          for(let k=0;k<blinds;k++) rect(23,31+k*6,85,5,'#efcc9f')
          rect(23,31+blinds*6,85,8,'#18214854')
        }
        rect(62,30,6,108,'#fff9e9');rect(21,73,88,5,'#ffecc7')
        path('M8 135H119L110 159H21Z','#622d4255')
        rect(8,132,111,12,'#efd7b6')
        rect(8,132,111,5,'#fff')
        if(!tower&&rand()<.29) {
          for(let k=0;k<11;k++) ellipse(22+k*8,124+rand()*5,7,6+rand()*9,pick(['#428041','#8dc544','#4c9d4b']),rand())
          rect(18,127,91,12,'#b74a3d')
        }
        c.restore()
      }
    }
    relief=.57
  } else if(name==='poster2') {
    rect(0,0,512,512,'#fff0d7')
    rect(13,13,486,486,grad(13,485,'#ed154e','#fb6046','#ffbe43'))
    for(let j=0;j<18;j++) {
      c.save();c.translate(257,278);c.rotate(j*TAU/18)
      path('M0 0L-23 -216 32 -246Z','#fff8a639')
      c.restore()
    }
    circle(256,263,149,'#0c4379')
    star(256,261,136,'#ffcf10','#fff89b',8)
    label('ALL DAY',259,114,110,'#fff5c8',418,'#222253',16)
    label('EXPRESS',256,457,107,'#fff9d8',433,'#20305a',17)
    grain(1700,3)
  } else if(name==='poster') {
    rect(0,0,512,512,'#fff3cf')
    rect(12,12,488,488,grad(12,488,'#344cab','#00bad5','#ffe26a','#ff6b38'))
    circle(323,198,137,'#ffec80')
    for(let i=0;i<15;i++) {
      const x=i*37-15,h=rand()*110+27
      rect(x,355-h,47,h,'#53509f')
      for(let j=0;j<4;j++) rect(x+9,364-h+j*17,22,7,'#ffbb63')
    }
    path('M14 374C112 233 215 422 498 244V496H14Z','#163476')
    path('M14 413Q169 244 498 304L498 322Q208 279 14 478Z','#ef3f60','#fff2ac',7)
    label('BAY LINE',254,117,99,'#fff4ce',451,'#173071',12)
    label('SUNSET  •  09',312,462,49,'#ffca46',348)
    grain(1600,3)
  } else if(name==='awning') {
    for(let x=0;x<512;x+=64) {
      rect(x,0,64,512,x%128?'#fff4ce':'#ea4138')
      rect(x,0,7,512,'#5a17422a')
    }
    rect(0,0,512,512,grad(0,512,'#49183888','#ffbb4000','#ffffff21','#590d327a'))
    grain(1700,2)
  } else if(name==='roof') {
    rect(0,0,512,512,'#becddd')
    for(let i=0;i<512;i+=32) {
      rect(i,0,32,512,'#667b92')
      rect(i+3,0,28,512,'#b3c6d4')
      rect(i+5,0,4,512,'#f2fdff')
      rect(i+25,0,3,512,'#99afbf')
    }
    for(const y of [12,256,489]) {
      rect(0,y,512,6,'#617590');rect(0,y,512,2,'#edf9ff')
      for(let x=0;x<512;x+=32) bolt(x+12,y+2,1.56)
    }
    for(const y of [46,341]) {
      rect(123,y,266,105,'#4c6382',12);rect(129,y-4,254,104,'#f4ffff',11)
      for(let i=0;i<9;i++) rect(145,y+6+10*i,222,7,'#607899',2)
    }
    grain(2000,2.2,2)
    relief=1.64
  } else if(name.startsWith('side')) {
    const id=Number(name.at(-1))
    const [body,dark,trim]=trains[id].map(col=>'#'+col.toString(16).padStart(6,'0'))
    rect(0,0,512,512,grad(0,512,'#bdcbce','#fffdef','#ceecff','#d0e3ee','#7a87a1'))
    rect(0,0,512,64,body)
    rect(0,58,512,196,'#193457')
    rect(0,237,512,16,dark)
    rect(0,255,512,23,body);rect(0,281,512,13,trim)
    for(let x=0;x<512;x+=64) {
      rect(x,0,1,512,'#33385677');rect(x+1,0,1.4,512,'#fff7e67d')
      for(const y of [34,246,311,492]) bolt(x+6,y,1.44)
    }
    for(const x of [6,85,164,243,322,401]) glass(x,76,69,144)
    // A different screen-printed mural for each fleet. Layer airbrush clouds,
    // broken outlines, shadows, angular letters, highlights and paint runs.
    const mural=[
      ['#ff3260','#ffb92a','#ae32ce','FLY'],['#8d30eb','#27eff1','#ff4187','ZIP'],
      ['#18dec6','#ff6372','#1668ef','POP'],['#13e3c9','#fff82c','#ff376e','GO!'],
      ['#ff9e16','#fff859','#ec3e79','JET']
    ][id]
    for(let i=0;i<132;i++) {
      const x=rand()*512,y=318+rand()*148,r=rand()**3*29+2
      ellipse(x,y,r,r*1.92,mural[i%3])
      if(i%7===0) rect(x,y,1+rand()*3,rand()*(490-y),mural[i%3],2)
    }
    for(let j=0;j<2;j++) {
      c.save();c.translate(37+j*242,409);c.transform(1,-.22,-.22,1,0,0)
      path('M-58 38L-79-87 -26-44 -3-132 34-62 92-95 65 1 114 31 12 64Z',mural[2],'#1c1943',7)
      path('M-47 23L-58-41 -9-18 -3-65 27-22 54-59 46 17Z',mural[0],'white',3)
      c.restore()
    }
    c.save();c.translate(255,387);c.transform(1,-.24,-.12,1,0,0)
    const word=mural[3]
    label(word,0,68,171,mural[2],198,'#121745',25)
    label(word,0,56,171,'#fefeee',198,'white',18)
    label(word,0,56,171,grad(-77,140,'#fff870',mural[1],mural[0]),198,'#13204c',10)
    path('M-99 74Q-15 53 105 86L-39 86 60 98 -102 95Z',mural[1],'#152043',5)
    star(85,-83,25,'#fcfcbd','#142153',5)
    c.restore()
    for(const x of [69,366]) {
      rect(x-3,45,83,440,'#203254',6)
      rect(x,49,77,431,grad(49,431,'#cfebfb','#fff','#95acbe','#e3f0f7','#9baab2'),4)
      rect(x+37,49,3,431,'#475476')
      for(const d of [5,43]) {
        glass(x+d,82,29,132)
        rect(x+d+11,252,5,49,'#253355',2)
        rect(x+d+13,256,2,38,'#d8eff3')
      }
      rect(x,442,77,14,trim)
      for(let k=0;k<4;k++) rect(x+2,465+k*4,73,2,'#4d5871')
    }
    rect(0,474,512,38,grad(474,38,'#1b193000','#46324098'))
    for(let i=0;i<620;i++) rect(rand()*512,495-rand()**3*73,rand()*2,rand()*21,'#67444942')
    grain(2300,3,.18)
    relief=.43
  } else if(name==='cab') {
    rect(0,0,512,512,'#142441')
    glass(3,6,506,493)
    for(let i=0;i<6;i++) {
      const x=26+i*81
      rect(x,41,51,12,'#9becff4b',6)
    }
    path('M14 469L355 159 466 119 121 472Z','#bef7ff23')
    path('M20 472L173 337M473 476L340 327',null,'#0b1d35',11)
    path('M111 336L234 331M263 316L382 339',null,'#0b1d35',8)
    rect(11,482,490,6,'#6295ad')
    relief=.12
  } else if(name.startsWith('route')) {
    rect(0,0,512,512,'#132035')
    const id=Number(name.at(-1))
    const route=['BAY LINE','DOWNTOWN','SUNSET','HARBOR','EXPRESS'][id]
    label(route,298,352,271,'#ffce3d',378)
    c.save();c.translate(55,256);c.scale(1,5);circle(0,0,43,'#ffc72c');label('R'+(id+1),0,17,52,'#18214b',68);c.restore()
    for(let x=0;x<512;x+=4) rect(x,0,.77,512,'#1a224456')
    relief=0
  } else if(name==='hazard') {
    rect(0,0,512,512,grad(0,512,'#ffcda6','#fffef1','#fcf2df','#d4af9c'))
    for(let x=-256;x<640;x+=128) path('M'+x+' 0h64l-92 512h-64Z',grad(0,512,'#ff563e','#ff2523','#b81732'))
    rect(0,0,512,17,'#fff9');rect(0,482,512,30,'#4f173e66')
    for(const x of [18,494]) for(const y of [42,460]) bolt(x,y,7)
    for(let i=0;i<188;i++) rect(rand()*512,rand()<.5?rand()*44:512-rand()*54,2+rand()*8,rand()*8,'#81464b88')
    grain(3100,2.1)
  } else if(name==='ramp') {
    rect(0,0,512,512,'#703036')
    for(let j=0;j<512;j+=64) {
      rect(0,j,512,60,grad(j,60,'#ffd263','#ff9c27','#ec6018'))
      rect(0,j,512,4,'#ffeb86')
      for(const x of [43,469]) bolt(x,j+20,5)
    }
    path('M53 246L256 44 459 246V416L256 219 53 416Z','#ffbc24','#a63728',13)
    path('M53 246L256 44 459 246V332L256 135 53 332Z','#fffbd3')
    for(const x of [0,484]) rect(x,0,28,512,'#385078')
    grain(2300,2.9)
    relief=1.17
  } else if(name==='coin') {
    rect(0,0,512,512,'#ff9505')
    const sun=c.createRadialGradient(151,99,15,222,209,303)
    sun.addColorStop(0,'#fffed7');sun.addColorStop(.48,'#ffed45');sun.addColorStop(1,'#ff9f09')
    circle(256,256,255,sun)
    circle(256,256,229,'#fff28c')
    circle(256,250,219,'#b95602')
    circle(256,259,208,grad(50,405,'#e87900','#ffa711','#ffed54'))
    for(let i=0;i<36;i++) circle(256+cos(TAU*i/36)*239,256+sin(TAU*i/36)*239,3.5,'#fffc9e')
    star(256,268,174,'#f58306','#b94a02',19)
    star(256,249,174,sun,'#fffab7',10)
    path('M256 248L256 75 207 180 97 193Z','#ffffb1')
    path('M256 248L356 384 344 270 422 198Z','#ffb52f')
    relief=2.8
  } else if(name==='leaf') {
    rect(0,0,512,512,grad(0,512,'#fff8b4','#c3e9ad','#609997'))
    for(let j=0;j<880;j++) {
      const x=rand()*512,y=rand()*512,w=4+rand()*14,a=(rand()-.5)*1.95
      ellipse(x,y+6,w,.68*w,'#264f665a',a)
      ellipse(x,y,w,.65*w,pick(['#f5f89ecc','#f5ffcb98','#80bd8fa6','#ffe88777','#5f9d7d89']),a)
      ellipse(x-4,y-3,w*.6,.21*w,'#fff7b964',a)
    }
    relief=1.24
  } else if(name==='bark') {
    rect(0,0,512,512,'#ca7c49')
    for(let i=0;i<100;i++) {
      const y=rand()*512
      path('M'+(rand()*512)+' '+y+'q48 4 104 1t122 6',null,i%2?'#693538ae':'#ffbc727f',rand()*12+2)
    }
    grain(2400,3,.6)
    relief=1.54
  } else if(name==='canvas') {
    rect(0,0,512,512,grad(0,512,'#c6b3bf','#fff','#f5e9db','#c7c0c6'))
    for(let j=0;j<512;j+=8) {
      rect(j,0,2,512,'#82677b29')
      rect(0,j,512,2,'#fffdea52')
    }
    grain(2400,2)
    relief=.62
  } else if(name==='fur') {
    rect(0,0,512,512,'#fff3de')
    for(const [x,y,w,h] of [[109,62,108,147],[343,170,83,55],[37,273,57,80],[418,390,84,126],[212,221,27,34]]) {
      ellipse(x,y,w,h,'#b95227')
      ellipse(x-10,y+30,w*.87,h*.83,'#9d4026')
    }
    grain(1600,2,.4)
    relief=.23
  } else if(name==='lava') {
    rect(0,0,512,512,'#ffd642')
    for(let y=-1;y<=5;y++) for(let x=-1;x<=5;x++) {
      const u=x*102.4+51.2*(y&1),v=y*102.4
      path('M'+u+' '+v+'l52 -31 43 32 -13 53 -47 23 -38 -24Z','#b52b29','#ff7414',13)
      ellipse(u+30,v+17,22,13,'#6a2940')
    }
  } else {
    const text=name.slice(4)
    rect(0,0,512,512,'#18294c')
    rect(13,13,486,486,'#fffce1',78)
    rect(32,32,448,448,'#113875',65)
    if(text==='bolt') {
      path('M288 51L96 288H234L197 463 409 225H285L351 58Z','#ffc826','#fff9c8',21)
      path('M288 51L96 288H161L333 59Z','#fff79a')
    } else label(text,256,384,372,'#ffde29',386,'#092346',16)
    relief=.26
  }
  return surface(canvas,relief)
}

export function createModels() {
  const cache=new Map()
  return {
    geometry:sculptures(),
    texture(name) {
      if(!name) return {}
      if(!cache.has(name)) cache.set(name,paintSurface(name))
      return cache.get(name)
    }
  }
}

// Local -Z is the front of a train or sign. The characters face +Z.
function kit({at,draw}) {
  function shape(key,p,x,y,z,w,h,d,c,m='matte',rx=0,ry=0,rz=0,tex='',intensity=1) {
    draw(key,at(p,x,y,z,rx,ry,rz,w,h,d),c,m,tex,intensity)
  }
  const box=(p,x,y,z,w,h,d,c,m='matte',rx=0,ry=0,rz=0,key='round',tex='')=>shape(key,p,x,y,z,w,h,d,c,m,rx,ry,rz,tex)
  const oval=(p,x,y,z,w,h,d,c,m='cloth',rx=0,ry=0,rz=0,key='oval')=>shape(key,p,x,y,z,w,h,d,c,m,rx,ry,rz)
  const tube=(p,x,y,z,r,h,c,m='metal',rx=0,rz=0)=>shape('tube',p,x,y,z,r,h,r,c,m,rx,0,rz)
  const ring=(p,x,y,z,r,c,m='chrome',rx=0,thin=false)=>shape(thin?'piping':'ring',p,x,y,z,r,r,r,c,m,rx)
  function link(p,a,b,r,col,m='metal',key='tube') {
    const x=b[0]-a[0],y=b[1]-a[1],z=b[2]-a[2]
    shape(key,p,(a[0]+b[0])*.5,(a[1]+b[1])*.5,(a[2]+b[2])*.5,r,hypot(x,y,z),r,col,m,atan2(hypot(x,z),y),atan2(x,z))
  }
  const shade=(p,x,y,z,w,d,intensity=.57)=>shape('floor',p,x,y,z,w,1,d,0xffffff,'shade',0,0,0,'',intensity)
  const glow=(p,x,y,z,r,c,intensity=.42,angle=0,key='glow')=>shape('plane',p,x,y,z,r,r,1,c,key,0,0,angle,'',intensity)
  return {at,draw,shape,box,oval,tube,ring,link,shade,glow}
}

// A crown is built in successive whorls, with a dark skirt, a mass of
// irregular leaf clumps and small, bright sprays above the outer branches.
function foliage(a,p,leaves,seed,near) {
  const {shape}=a
  const lobes=near?14:7
  for(let j=0;j<lobes;j++) {
    const q=j/lobes,t=j*2.399+seed*7,y=q*1.12
    const r=(.68-q*.43)*(.83+.29*hash(seed+j)),w=.46+.18*hash(j*3+seed)
    const x=r*cos(t),z=r*sin(t)
    const col=leaves[q<.28?0:q<.81?1:2]
    shape('leaf',p,x,y,z,w,w*.83,w*1.05,col,'leaf',0,t,0,'leaf')
    if(near&&j%3) {
      shape('leaf',p,x*1.29,y+.29,z*1.36,.356,.24,.33,leaves[q<.44?1:2],'leaf',0,t,.23,'leaf')
      shape('leaf',p,x*1.54,y+.39,z*1.59,.154,.137,.18,leaves[2],'leaf',0,-t,0,'leaf')
      for(let k=0;k<4;k++) {
        const angle=t+k*1.6
        shape('sprig',p,x+.43*cos(angle),y+.294,z+.43*sin(angle),.171,.224,.189,leaves[q<.27?1:2],'leaf',.37,angle,-.23)
      }
    }
  }
}
function tree(a,x,y,z,seed,p,near) {
  const {at,draw}=a
  const size=.81+.39*hash(seed*5)
  const root=at(null,x,y,z,0,seed,0,size,size,size)
  draw('trunk',root,0xe2ab8b,'wood','bark')
  for(let i=0;i<(near?5:3);i++) draw('branch',at(root,0,9+1.6*i,0,0,i*2.41,.11*i),white,'wood','bark')
  foliage(a,at(root,0,21,0,0,0,0,13,11,14),p.leaves,seed,near)
}
function skyLine(a,c,p,time) {
  const {at,shape,box}=a
  for(let i=0;i<17;i++) {
    const angle=TAU*i/17+time*.0023
    const r=829+hash(i)*140
    const cloud=at(null,c.eye[0]+sin(angle)*r,c.eye[1]+79+hash(i+3)*184,c.eye[2]+cos(angle)*r,0,angle)
    for(let j=-3;j<=3;j++) {
      const h=(1-.219*abs(j))*(37+hash(i+j*5)*68)
      shape('cloud',cloud,j*35,0,0,64,h,59,0xfffafa,'cloud',0,hash(j)*TAU)
    }
  }
  // Receding landmarks seen above the lower apartments, beyond the tracks.
  const facing=c.home>.48?-1:1
  for(let i=-9;i<=9;i++) {
    const d=hash(i+11)
    const z=c.z+facing*(c.menu?250+d*64:339+d*76)
    const tower=at(null,i*36,0,z,0,facing<0?PI:0)
    const h=31+hash(i+45)*68+(i%4===0?23:0)
    const tint=i%3?0x89bfd9:0xc1dff0
    box(tower,0,h/2,0,36,h,36,tint,'far',0,0,0,'box','tower')
    box(tower,0,h,0,29,9,25,tint,'far',0,0,0,'box')
    if(i%3===0) {
      box(tower,0,h+8,0,19,14,16,0x7daccc,'far',0,0,0,'box')
      box(tower,0,h+22,0,.8,29,.8,0x7daccc,'far',0,0,0,'box')
    }
  }
}
function building(a,s,z,seed,p,near) {
  const {at,shape,box,tube}=a
  const floors=1+floor(hash(seed+20)*2.95),height=floors*29
  const tint=p.homes[floor(hash(seed)*p.homes.length)]
  const x=s*(73+hash(seed+3)*22)
  const house=at(null,x,0,z)
  box(house,0,height/2,0,42,height,58,tint,'far',0,0,0,'long')
  for(let k=0;k<floors;k++) {
    const y=14.5+k*29
    shape('panel',house,-s*21.12,y,0,1,29,57.99,tint,'stone',0,s>0?PI:0,0,'facade')
    for(const face of sides) shape('plane',house,0,y,face*29.14,42,29,1,tint,'stone',0,face===1?PI:0,0,'facade')
    if(near&&k===0) for(const j of [-1,1]) {
      const awning=at(house,-s*23,y+7,j*14,0,s>0?PI/2:-PI/2)
      box(awning,0,0,0,23,1.7,8,white,'paint',-.3,0,0,'box','awning')
      box(awning,0,-1.63,-3.74,23,2,.47,white,'paint',0,0,0,'box','awning')
    }
  }
  box(house,0,height-.6,0,44,2.3,60,0xffe0b0,'far',0,0,0,'long')
  box(house,0,height+1,0,45,1.86,61,0xb74431,'far',0,0,0,'long')
  box(house,0,height+3,0,39,3.14,55,0xdd683b,'far',0,0,0,'long')
  if(hash(seed)>.6) {
    tube(house,0,height+11,0,7,16,0xc85c3e,'paint')
    for(const y of [5,15,19]) tube(house,0,height+y,0,7.4,1.08,0x254a65)
  } else {
    box(house,4,height+5,-14,6,12,6,0xb95039,'far',0,0,0,'box','brick')
    box(house,4,height+11,-14,7,1.23,7,0xffcca1,'far',0,0,0,'box')
  }
  if(near) {
    box(house,-6,height+5.8,15,13,3.4,14,0xc4cecd,'metal',0,0,0,'box','roof')
    for(const dz of [-21,19]) {
      const balcony=at(house,-s*22.5,height-10.6,dz,0,s>0?PI/2:-PI/2)
      box(balcony,0,0,0,11.5,.87,4.32,0xffe0a9,'matte',0,0,0,'box')
      box(balcony,0,3.3,-1.93,11.24,.41,.34,0x215173,'metal',0,0,0,'box')
      for(let j=-3;j<=3;j++) box(balcony,j*1.78,1.74,-1.93,.24,3.22,.27,0x265676,'metal',0,0,0,'box')
    }
  }
}
function platform(a,s,z) {
  const {box,link,shape}=a
  for(const off of [-22,22]) {
    box(null,s*31.74,19,z+off,1.56,24,1.58,0x154267)
    link(null,[s*32,21,z+off],[s*39,29,z+off],.59,0x23516b)
    link(null,[s*32,23,z+off],[s*29,29,z+off],.52,0x296380)
  }
  box(null,s*39.2,30,z,22.1,1.9,59,0x33a3bb,'metal',0,0,0,'long','roof')
  box(null,s*28.37,29.4,z,1.32,2,59,0x126384,'paint',0,0,0,'long')
  box(null,s*28.2,28.63,z,1.68,.59,59,gold,'paint',0,0,0,'long')
  for(let j=-1;j<=1;j++) box(null,s*32,28.67,z+j*18,2.12,.93,14,0xffdb80,'bulb',0,0,0,'box')
  box(null,s*31.45,24,z,1.44,7,33,0x143363,'paint',0,0,0,'long')
  shape('panel',null,s*30.56,24,z,1,6.5,32,white,'neon',0,s===1?PI:0,0,'route0')
}
function streetLamp(a,s,z) {
  const {at,tube,shape,box,link}=a
  const post=at(null,s*32.08,11.63,z,0,s<0?PI:0)
  const blue=0x204360
  tube(post,0,7.68,0,.413,15.4,blue)
  tube(post,0,1.67,0,.74,3.34,blue)
  for(const y of [3.42,13.87,15.14]) tube(post,0,y,0,.573,.43,gold,'paint')
  box(post,-1.85,15.64,0,4.91,.62,.723,blue,'metal')
  link(post,[0,12.81,0],[-3.51,15.61,0],.192,blue)
  tube(post,-4.24,15.1,0,.276,1.22,blue)
  tube(post,-4.24,14.36,0,1.178,.422,blue)
  shape('oval',post,-4.24,13.793,0,.979,.834,.976,0xffd576,'neon')
}
function arch(a,z,near) {
  const {at,box,tube,link,glow}=a
  const root=at(null,0,0,z)
  const steel=0x285478,light=0x487996
  for(const s of sides) {
    const pole=at(root,30*s,0,0)
    box(pole,0,28,0,1.51,56,2,steel,'metal',0,0,0,'box')
    for(const j of [-1,1]) box(pole,.84*j,28,0,.35,56,2.59,light,'metal',0,0,0,'box')
    box(pole,0,13,0,2.5,4,2.82,gold,'enamel')
    link(root,[s*30,42,0],[s*18,53,0],.7,light,'metal')
    for(const dz of sides) {
      const lamp=at(root,24*s,42,dz*1.7,0,dz===1?PI:0)
      box(lamp,0,1.5,.3,1,18,1,steel,'metal',0,0,0,'box')
      box(lamp,0,0,0,4.78,10.33,2.4,0x122844,'paint',0,0,0,'cab')
      for(const k of sides) {
        const col=k===s?(k<0?0x19ff97:0xff241d):0x29324b
        tube(lamp,0,k*2.16,-1.25,1.88,.56,0x0f1731,'metal',PI/2)
        tube(lamp,0,k*2.16,-1.59,1.48,.31,col,k===s?'bulb':'matte',PI/2)
        if(near) box(lamp,0,k*2.16+1.63,-2.2,3.81,.49,2.33,steel,'metal',.24)
        if(k===s) glow(lamp,0,k*2.16,-2,9,col,.77)
      }
    }
    if(near) {
      tube(root,17*s,52.2,0,.53,4,steel)
      for(let j=0;j<3;j++) tube(root,17*s,50.82+j*.71,0,.96,.34,white)
    }
  }
  for(const k of sides) box(root,0,55+1.84*k,0,62,.89,2.34,steel,'metal',0,0,0,'box')
  for(let j=-28;j<=28;j+=4) box(root,j,55,0,.62,5.63,1.26,light,'metal',0,0,(j/4)%2?.83:-.83,'box')
}
function scenery(a,g,c,p) {
  const {box,at,shape,glow}=a,time=g.scene[7],lava=!c.menu&&g.state[37]===2
  skyLine(a,c,p,time)
  const first=c.home>.001?-17:floor((c.z-80)/24)
  const last=c.menu?3:Math.ceil((c.z+520)/24)
  for(let j=first;j<last;j++) {
    const z=24*j+12,near=abs(c.z-z)<162
    for(let i=-1;i<=1;i++) {
      const x=i*20
      shape('floor',null,x,0,z,20,1,24,white,lava?'neon':'ground',0,0,0,lava?'lava':'bed')
      for(let k=0;k<6;k++) {
        const shade=hash(j*119+k+i*8)
        box(null,x,.165,z+k*4-10,16.76,.33,2.12,shade>.7?0xf5ba93:shade<.26?0xd4b6b4:0xffebd6,
          near?'wood':'stone',0,0,0,near?'tie':'box','wood')
      }
      for(const side of sides) {
        const offset=x+5.23*side
        box(null,offset,.526,z,1.08,.38,24,0x58424a,'ground',0,0,0,'long')
        box(null,offset,.757,z,.69,.21,24,0xb5bdcb,'chrome',0,0,0,'long')
      }
    }
    if(lava) for(const x of [-10,10]) glow(null,x,1+sin(z+time*3),z,7,0xff9416,.64)
  }
  for(let i=floor(first*.4);i<Math.ceil(last*.4);i++) {
    const z=i*60+30,near=abs(z-c.z)<212
    for(const s of sides) {
      const seed=i*4+s
      const station=abs(i%5)===3
      box(null,s*36,5.5,z,8,11,60,0x567749,'ground',0,0,0,'long','leaf')
      shape('panel',null,s*31.89,5.5,z,1,11,60,p.brick,'stone',0,s===1?PI:0,0,'brick')
      box(null,s*31.84,11,z,2.56,1.06,60,0xffd89a,'matte',0,0,0,'long')
      box(null,s*31.74,.85,z,3.78,1.7,60,0x90615c,'ground',0,0,0,'long')
      box(null,s*31.84,5.7,z-29,2.73,11.88,2.94,0xc56445,'matte',0,0,0,'box')
      box(null,s*31.84,11.96,z-29,3.57,1.04,3.45,0xffca8f,'matte')
      box(null,s*83,3,z,92,6,60,0xe4b194,'ground',0,0,0,'long','brick')
      box(null,s*47,7,z,14,2.6,60,0x3c8c66,'ground',0,0,0,'long','leaf')
      if(near&&abs(i%3)===1) {
        box(null,s*31.38,6.05,z+7,.55,8.71,12.28,ink,'paint')
        shape('panel',null,s*31.05,6.05,z+7,1,8.24,11.85,white,'paint',0,s>0?PI:0,0,s>0?'poster2':'poster')
      }
      if(station) platform(a,s,z)
      else {
        if(near&&(i+s)%2===0) streetLamp(a,s,z-28.5)
        if(near) {
          for(let k=-1;k<=1;k++) {
            const bush=at(null,s*41.71,11.93,z+19*k,0,seed+k,0,6,3.41+hash(seed+k)*3.5,7.98)
            foliage(a,bush,p.leaves,seed+k,false)
          }
        }
        if(hash(seed)>.14||g.state[36]===3) tree(a,s*40,6,z+13*s,seed,p,near)
      }
      if(hash(seed+43)>.17) building(a,s,z,seed,p,near)
      const tower=72+hash(10*seed)*84
      box(null,s*142,tower/2,z,47,tower,53,0x90bdde,'far',0,0,0,'long','tower')
      box(null,s*142,tower,z,37,18,47,0x7eacd9,'far',0,0,0,'box')
    }
  }
  for(let z=62+148*floor((first*24-62)/148);z<last*24;z+=148) {
    // A rooftop or airborne camera can see the wires between it and the
    // runner. Cull the entire near span before drawing either end.
    if(!c.menu&&c.eye[1]>42&&z<c.z+34) continue
    // The previous span is still visible after passing under its support.
    if(!c.menu||z<0) {
      for(const s of sides) a.draw('wire',at(null,s*17,51,z),0x233454,'metal')
    }
    if(c.menu&&z>0||c.chase>.75&&z<c.z-14) continue
    arch(a,z,abs(z-c.z)<243)
  }
}

function train(a,x,y,z,len,variant,moving=false,reverse=false) {
  const {at,box,shape,tube,ring,glow,shade}=a
  const id=moving?4:variant%4,[body,base,trim]=trains[id]
  const cars=max(1,Math.round(len/56.25)),depth=len/cars
  const root=at(null,x,y,z,0,reverse?PI:0)
  for(let i=0;i<cars;i++) {
    const p=at(root,0,0,depth*(i+.5))
    shade(p,0,.89,0,26,depth*1.52,.92)
    box(p,0,3.5,0,14.51,4.7,depth-.92,0x20233c,'metal',0,0,0,'car')
    box(p,0,15.1,0,16.82,23.5,depth-1.03,body,'paint',0,0,0,'car')
    box(p,0,26.02,0,16.18,3.88,depth-1.48,0xb8cdd1,'metal',0,0,0,'car')
    shape('floor',p,0,27.99,0,13.61,1,depth-3.7,white,'metal',0,0,0,'roof')
    for(const s of sides) {
      for(const t of sides) {
        tube(p,s*6.57,2.97,t*depth*.31,2.56,2.1,ink,'metal',0,PI/2)
        tube(p,s*7.63,2.97,t*depth*.31,1.39,.24,0x7a8490,'metal',0,PI/2)
      }
      shape('panel',p,8.43*s,14.73,0,1,19.48,depth-5.55,white,'coach',0,s<0?PI:0,0,'side'+id)
      box(p,s*8.39,4.49,0,.56,1.07,depth-4,base,'metal',0,0,0,'long')
      box(p,s*8.38,24.59,0,.42,.41,depth-5.52,trim,'paint',0,0,0,'long')
      box(p,s*7.74,26.95,0,.68,.65,depth-3.61,0xcfe2e6,'chrome',0,0,0,'long')
      // The chrome lips cast fine shadows across each recessed door.
      for(const t of [-1,1]) box(p,s*8.56,14.02,t*(depth-5.55)*.29,.33,18.8,.32,0xc2d2e3,'chrome',0,0,0,'box')
    }
    if(i) box(p,0,14,-depth*.5,13.91,23.79,3.05,0x273048,'matte',0,0,0,'cab')
  }
  for(const end of [0,len]) {
    const p=at(root,0,0,end,0,end===0?0:PI)
    box(p,0,15.06,1.73,16.9,23.34,3.56,body,'enamel',0,0,0,'cab')
    box(p,0,18.43,1.28,15.95,14.43,3.11,base,'enamel',0,0,0,'cab')
    box(p,0,18.38,.98,15.43,13.78,2.99,0x112745,'glass',0,0,0,'cab')
    box(p,0,17.26,-.16,14.52,9.74,.99,0x497791,'chrome',0,0,0,'cab')
    shape('plane',p,0,17.16,-.674,13.65,9.21,1,white,'glass',0,0,0,'cab')
    shape('plane',p,0,23.53,-.57,10.33,2.22,1,white,'neon',0,0,0,'route'+id)
    for(const s of sides) {
      box(p,3.69*s,11.241,-.146,7.94,1.07,1.54,white,'paint',0,s*.048,s*.047,'cab')
      box(p,3.69*s,10.691,-.225,7.89,.364,1.36,trim,'enamel',0,s*.046,s*.047)
      box(p,s*7.074,18.177,-.063,.23,9.73,.612,0xc9ddeb,'chrome')
    }
    box(p,0,11.085,-.987,1.769,1.063,.292,base,'paint',0,0,0,'pad')
    box(p,0,11.12,-1.176,1.01,.171,.097,trim,'enamel')
    box(p,0,5.61,.08,16.12,2.19,2.38,base,'metal',0,0,0,'cab')
    box(p,0,4.68,-.46,15.54,.75,1.76,0x232c46,'metal')
    box(p,0,3.67,-1.04,5.67,2.45,2.45,0x212c40,'metal')
    box(p,0,3.63,-2.21,3.1,1.51,.8,0x454e66,'chrome')
    for(let j=0;j<4;j++) box(p,0,7.12+j*.753,-.167,5.61,.378,1.03,0x17243b,'metal')
    for(const s of sides) {
      box(p,s*6.26,23.58,-.33,.99,.59,.49,0xff6331,'bulb')
      box(p,s*4.41,26.03,.77,2.87,.47,1.72,trim,'neon')
      box(p,s*5.33,5.69,-1.14,3.47,.274,.21,0x8399aa,'chrome')
      tube(p,s*5.38,8.38,.02,1.98,1.57,0x182742,'metal',PI/2)
      ring(p,s*5.38,8.38,-.81,1.48,0xc2dae3,'chrome')
      tube(p,s*5.38,8.38,-.84,1.19,.44,moving?0xfff9c3:0xffcd60,moving?'bulb':'neon',PI/2)
      glow(p,s*5.38,8.38,-1.21,moving?13:6.9,0xffbc40,moving?.95:.26)
      if(moving&&!end) glow(p,s*5.38,8.38,-1.33,11,0xffdf95,.76,.09,'spark')
    }
  }
}
function obstacle(a,palette,k,v,x,y,z,w,h,len,t) {
  const {at,shape,box,glow,tube,shade}=a
  if(k<2) {train(a,x,y,z,len,v,k===1);return}
  if(k===2) {
    shape('ramp',null,x,y+.28,z,w,h,len,white,'paint',0,0,0,'ramp')
    const pitch=-atan2(h,len),length=hypot(h,len)
    for(const s of sides) box(null,x+s*(w/2-.28),y+h/2+.55,z+len/2,.91,.88,length,0xffba24,'metal',pitch,0,0,'long')
    for(let j=0;j<4;j++) {
      const q=(j+.67)/4,motion=.5+.5*cos(t*8-j*1.57)
      const mark=at(null,x,y+h*q+.43,z+len*q,pitch)
      for(const s of sides) box(mark,s*w*.2,0,0,w*.5,.12,1.06,0xffed65,motion>.53?'bulb':'neon',0,s*.61)
    }
    return
  }
  const p=at(null,x,0,z+len/2)
  shade(p,0,.891,0,w*1.57,len+8,.68)
  if(k===6) {
    foliage(a,at(p,0,h*.17,0,0,0,0,w*.52,h*.63,len*.59),palette.leaves,v+2,true)
    return
  }
  if(k===8) {
    const n=Math.ceil(len/42)
    for(let i=0;i<n;i++) {
      const q=at(p,0,h*.5,len*((i+.5)/n-.5)),side=x<0?1:-1
      box(q,0,0,0,w,h,len/n,0x374461,'matte',0,0,0,'long')
      shape('panel',q,side*w*.51,0,0,1,h,len/n,0x787998,'stone',0,side<0?PI:0,0,'brick')
      box(q,side*w*.55,6,0,.51,1.26,len/n*.78,0xffcb5b,'neon',0,0,0,'long')
    }
    return
  }
  if(k===7) {
    box(p,0,y+h*.5,0,w,h,len,0x75829b,'metal')
    for(const f of [.08,.92]) box(p,0,y+h*f,0,w+.6,3,len+.7,0x455572,'metal')
    shape('plane',p,0,y+h*.32,-len*.51,w,7,1,white,'paint',0,0,0,'hazard')
    return
  }
  if(k===9) {y=0;h=16}
  for(const s of sides) {
    box(p,s*(w/2-1),.92,0,2.84,1.44,5.2,ink,'metal')
    box(p,s*(w/2-1),.5*(h+y),0,1.72,h+y,len,0xf18d19,'metal')
    tube(p,s*(w/2-1),y+h+.18,0,1.21,.53,ink)
    tube(p,s*(w/2-1),y+h+.96,0,.89,1.27,gold,'bulb')
    glow(p,s*(w/2-1),y+h+1,-1.18,6.8,0xffad19,.55+.27*sin(t*9))
  }
  const base=k===3?2.4:y
  box(p,0,(h+y+base)/2,0,w,h+y-base,len,ink,'metal')
  const sign=k===9?'?':k===4?'↓':k===5?'×':'↑'
  const span=(h+y-base-.7)/(k===5?3:1)
  for(let i=0;i<(k===5?3:1);i++) shape('plane',p,0,base+.35+span*(i+.5),-len*.5-.04,w-.63,span-.13,1,white,'paint',0,0,0,'hazard')
  shape('plane',p,0,(h+y+base)/2,-len*.5-.1,6.5,6.5,1,white,'paint',0,0,0,'sign'+sign)
}

let drawing
export function drawScene(api,g,c,palette) {
  if(drawing?.api!==api) drawing={api,...kit(api)}
  const a=drawing,f=g.objects,u=g.kinds,h=g.scene
  scenery(a,g,c,palette)
  if(c.home>.002) {
    train(a,-20,0,-32-96*c.chase,112.5,0,false,true)
    train(a,20,0,-43-96*c.chase,112.5,1,false,true)
  }
  if(!c.menu) for(let j=0;j<g.count*12;j+=12) {
    const category=u[j],kind=u[j+1],v=u[j+2],x=-f[j+4],y=f[j+5],z=f[j+6],w=f[j+7],height=f[j+8],depth=f[j+9]
    if(z>c.z+495||z+depth<c.eye[2]-10) continue
    if(category===0) {
      if(z+depth<c.z-4&&(kind>2||abs(x-c.x)<9)) continue
      obstacle(a,palette,kind,v,x,y,z,w,height,depth,h[7])
    } else if(category===3) {
      a.glow(null,x,y,z,w*4.2,u[j+11],f[j+10],z+h[7]*4,'spark')
    } else if(z>c.z-9) collectible(a,kind,v,x,y,z,h[7],u[j+3]&2)
  }
  chaseTeam(a,g,c)
  player(a,g,c)
}

// Hero. The head, shoulder girdle and pelvis have independent rotations.
// The stylized eye has a dark lash line above separate sclera and iris shells.
function heroHead(a,head,id,t,home) {
  const {at,draw,shape,oval,tube,ring,box,link}=a
  const [jacket,second,,skin,hair,accent]=outfits[id]
  draw('face',head,skin,'skin')
  oval(head,0,.32,-.44,1.72,1.51,1.49,hair,'hair')
  const blink=1-.94*max(0,1-abs(t%4.8-2.39)/.085)
  for(const s of sides) {
    oval(head,1.574*s,-.291,.096,.343,.485,.294,skin,'skin',0,0,-s*.25)
    oval(head,1.682*s,-.269,.306,.159,.275,.086,0xba5234,'skin',0,0,-s*.29)
    oval(head,1.691*s,-.58,.217,.094,.109,.093,accent,'chrome')
    const eye=at(head,.676*s,-.015,1.372,0,.35*s,-s*.04,1,blink,1)
    oval(eye,.001,.026,.007,.49,.59,.213,0x33182b,'hair')
    oval(eye,.004,-.013,.041,.464,.559,.207,0xfffbe9,'skin')
    const gaze=at(eye,-s*.052+.025*sin(t*1.7),.014,.218)
    oval(gaze,0,0,0,.322,.44,.108,0x30172a,'hair')
    oval(gaze,0,-.034,.018,.291,.39,.111,0x924119,'hair')
    oval(gaze,0,.029,.041,.254,.348,.114,0x17102a,'hair')
    oval(gaze,-.111,.176,.149,.099,.121,.037,white,'neon',0,0,0,'dot')
    oval(gaze,.167,-.118,.136,.045,.051,.028,0xffecd2,'neon',0,0,0,'dot')
    shape('brow',head,s*.692,.559+(s>0?.036:0),1.34,1,.87,1, hair,'hair',0,.44*s,-.075*s)
    for(let i=0;i<3;i++) {
      const x=.976+.161*i
      oval(head,x*s,-.574+.087*(i%2),1.329-i*.124,.05,.044,.048,0x98422d,'skin',0,0,0,'dot')
    }
    for(let j=0;j<4;j++) {
      const angle=.13+.67*j
      const lock=at(head,s*1.36*cos(angle),.72-.11*j,-.15-1.42*sin(angle),.19,s*(angle+1.07),.35*s)
      draw('curl',lock,hair,'hair')
    }
  }
  oval(head,-.029,-.414,1.488,.227,.173,.208,skin,'skin')
  oval(head,-.058,-.374,1.662,.11,.072,.04,0xffbc81,'skin')
  const mouth=at(head,.036,-.864,1.479,.23,0,.084,1.109,1.16,1.056)
  oval(mouth,0,-.111,-.026,.519,.227,.092,0x531b30,'hair')
  draw('smile',mouth,0x571e31,'hair')
  shape('smile',mouth,0,-.026,.036,.81,.79,.93,white,'skin')
  oval(mouth,.01,-.234,.018,.274,.082,.061,0xff627c,'skin')
  // Directional fringe, swept out under the snap closure of the tilted cap.
  for(let i=0;i<5;i++) {
    const x=(i-2)*.49
    const lock=at(head,x,.955+.047*i,1.19-.26*x*x,.65,.38*x,-1.18+.13*i,.816,.88,.836)
    draw('lock',lock,hair,'hair')
  }
  for(const s of sides) shape('curl',head,s*1.361,.96,.68,.83,.91,1,hair,'hair',.11,s*.83,s*.28)
  const cap=at(head,-.056,1.096,-.171,-.138,-.263,-.124)
  draw('crown',cap,jacket,'cloth','canvas')
  tube(cap,0,.104,0,1.91,.236,second,'cloth')
  tube(cap,0,.241,0,1.931,.048,accent,'cloth')
  draw('visor',at(cap,0,.08,-1.819,.09),ink,'cloth')
  draw('visor',at(cap,0,.18,-1.83,.09),second,'enamel')
  oval(cap,0,1.67,0,.206,.111,.206,second,'enamel')
  for(const s of sides) {
    oval(cap,s*1.475,.919,.979,.106,.098,.086,ink,'metal',0,0,0,'dot')
    for(let j=0;j<2;j++) {
      const y=.46+j*.33,r=[1.89,1.8][j]
      link(cap,[r*.86*s,y,r*.52],[(r-.14)*.86*s,y+.29,(r-.14)*.52],.026,accent,'cloth')
    }
  }
  box(cap,0,.43,1.806,1.863,.467,.192,ink,'cloth',0,0,0,'pad')
  box(cap,.635,.43,1.945,.404,.484,.125,accent,'chrome')
  box(cap,.635,.43,2.009,.228,.261,.051,second,'cloth')
  for(let i=-2;i<=1;i++) oval(cap,i*.247-.139,.443,1.931,.061,.058,.033,0xffbf38,'chrome',0,0,0,'dot')
  const patch=at(cap,0,.752,-1.891,-.242)
  tube(patch,0,0,0,.626,.174,ink,'cloth',PI/2)
  ring(patch,0,0,-.097,.57,accent,'paint',0,true)
  shape('plane',patch,0,0,-.11,.75,.75,1,white,'paint',0,0,0,'signbolt')
}

function shoe(a,p,jacket,second,boost,guard=false) {
  const {box,shape,draw,oval,link,ring,glow,at}=a
  const q=boost?at(p,0,.28,0,0,0,0,1.36,1.28,1.46):p
  const c=boost?0x53ef23:jacket,trim=guard?0x253144:white
  draw('sole',q,trim,'paint')
  shape('sole',q,0,-.542,0,1.01,.472,.99,boost?0x21ff91:0x182440,boost?'neon':'matte')
  draw('boot',q,c,guard?'hair':'cloth')
  box(q,0,.631,-.18,1.49,.47,1.66,second,'cloth',0,0,0,'pad')
  for(let j=0;j<6;j++) {
    const z=-.698+j*.428
    box(q,0,-.947+.061*max(0,z-1)**2,z,1.119,.068,.121,guard?0x3b4053:0x546299,'matte',0,0,0,'box')
  }
  box(q,0,.23,-1.031,.64,1.05,.17,trim,'paint')
  box(q,0,.146,-1.131,.5,.25,.048,second,'paint')
  if(!guard) {
    oval(q,0,-.168,1.362,.801,.318,.615,trim,'paint',.13)
    box(q,0,.52,.484,.91,.99,.29,c,'cloth',.42)
    for(let j=0;j<4;j++) {
      const z=.592+j*.211,y=.834-j*.182
      link(q,[-.416,y,z],[.416,y+.031,z],.071,white,'cloth')
      for(const s of sides) link(q,[s*.416,y,z],[s*.584,y-.272,z-.221],.069,white,'cloth')
    }
    for(const s of sides) {
      link(q,[s*.781,.18,-.574],[s*.853,-.11,.268],.11,trim,'cloth')
      link(q,[s*.853,-.11,.268],[s*.782,.095,.901],.11,trim,'cloth')
    }
    if(boost) {
      for(let i=0;i<4;i++) ring(q,0,-.83-i*.157,.283,.636,i%2?0xffe332:0x6cff1b,'neon',PI/2)
      glow(q,0,-.72,-.6,5.9,0x83ff29,.49)
    }
  }
}
function hand(a,p,s,skin,wave=false) {
  const {at,draw,oval}=a
  draw('palm',p,skin,'skin')
  for(let j=0;j<4;j++) {
    const offset=(j-1.5)*.209
    const length=(wave?.49:.26)*(1-.14*abs(j-1.5))
    const finger=at(p,offset,-.466,.052,wave?-.06:.78,0,offset*(wave?.81:.15))
    oval(finger,0,-length*.72,0,.128,length,.152,skin,'skin',0,0,0,'dot')
    if(!wave) oval(finger,0,-length*1.27,.105,.129,.152,.202,skin,'skin',0,0,0,'dot')
  }
  oval(p,-s*.41,-.195,.182,.203,.356,.21,skin,'skin',-.39,0,-s*.57)
}
function pack(a,root,second,denim,accent) {
  const {at,draw,box,tube,shape,link}=a
  draw('satchel',root,ink,'cloth','canvas')
  shape('satchel',root,0,.04,-.151,.934,.946,.959,second,'cloth',0,0,0,'canvas')
  box(root,0,-.394,-.973,2.449,1.89,.756,denim,'cloth',0,0,0,'pad','canvas')
  box(root,0,.411,-1.348,2.133,.105,.124,white,'cloth')
  box(root,.818,.212,-1.414,.132,.411,.094,accent,'chrome',0,0,-.34)
  shape('plane',root,0,-.483,-1.365,1.27,1.27,1,white,'paint',0,0,-.11,'signbolt')
  for(const s of sides) {
    link(root,[s*1.22,.82,-.68],[s*.83,1.33,-.72],.092,ink,'cloth')
    const can=at(root,1.497*s,-.029,-.315,0,0,-s*.216)
    tube(can,0,0,0,.434,2.1,white,'metal')
    tube(can,0,-.103,0,.453,1.48,s===1?0xff2f72:accent,'enamel')
    tube(can,0,1.094,0,.378,.311,0xa6bec6,'chrome')
    tube(can,0,1.359,0,.198,.264,ink,'matte')
    box(can,0,1.433,-.09,.36,.13,.298,white)
    tube(can,0,-.679,0,.476,.386,denim,'cloth')
  }
}
function jacketBody(a,p,id) {
  const {at,box,shape,draw,link,oval}=a
  const [jacket,second,,skin,,accent]=outfits[id]
  draw('hoodie',p,jacket,'cloth','canvas')
  draw('waistband',p,second,'cloth')
  shape('waistband',p,0,.292,0,1.006,.188,1.011,white,'cloth')
  shape('tube',p,0,4.33,.154,.68,1.27,.683,skin,'skin')
  draw('hood',at(p,0,3.81,-.28),second,'cloth','canvas')
  oval(p,0,3.72,1.006,.926,.717,.247,white,'cloth')
  box(p,0,1.762,1.163,.15,2.734,.102,ink,'cloth')
  box(p,0,1.8,1.227,.068,2.817,.054,0xeee2cc,'chrome')
  box(p,0,2.953,1.313,.225,.397,.089,accent,'chrome',0,0,.22)
  for(const s of sides) {
    const strap=at(p,s*1.221,2.974,.872,.1,s*.45,-s*.052)
    box(strap,0,.14,.057,.519,2.49,.362,ink,'cloth',0,0,0,'pad')
    box(strap,0,-.404,.269,.452,.359,.136,accent,'metal')
    box(strap,0,-.396,.347,.24,.158,.051,ink,'matte')
    link(p,[s*.47,3.13,1.219],[s*.79,4.044,1.041],.244,jacket,'cloth')
    link(p,[s*.64,3.687,1.349],[s*.73,2.41+.204*s,1.224],.067,white,'cloth')
    oval(p,s*.73,2.41+.204*s,1.224,.109,.142,.108,accent,'enamel')
    link(p,[s*1.309,.763,.754],[s*.763,1.461,1.009],.085,0xa53125,'cloth')
    link(p,[s*1.348,.819,.722],[s*.802,1.524,.997],.036,accent,'cloth')
  }
}

function jetpack(a,p,t,active) {
  const {at,box,tube,ring,oval,glow,shape}=a
  box(p,0,0,0,3.93,3.57,1.39,ink,'metal')
  const colors=[0xff1b56,0xff8721,0xffea27,0x29ff73,0x20d9ff,0x9653ff]
  for(const s of sides) {
    const tank=at(p,s*1.3,0,-.68,active?-.546:.13,0,s*(active?.076:-.152)),col=s>0?0x0ac9fb:0xf93a47
    tube(tank,0,0,0,.949,3.511,col,'paint')
    oval(tank,0,1.707,0,.936,.82,.937,gold,'chrome')
    tube(tank,0,2.55,0,.436,.43,ink,'metal')
    for(const k of sides) ring(tank,0,k*1.26,0,.917,white,'chrome',PI/2,true)
    tube(tank,0,-1.92,0,.777,.918,ink,'metal')
    tube(tank,0,-2.397,0,.645,.44,col,'bulb')
    if(!active) continue
    for(let j=0;j<16;j++) {
      const k=(j+t*23)%16,r=.37+.047*k,paint=colors[(j+(s>0?3:0))%6]
      const x=s*k*.103+sin(j*6.71)*k*.068,y=-2.42-k*.49,z=-k*.68
      const alpha=1-(k/16)**2,size=r*(3.83+.64*sin(j*7))
      shape('plane',tank,x,y,z,size,size,1,paint,'mist',.38,0,j*1.32,'',alpha)
      glow(tank,x,y,z,5.1*r,paint,.174*alpha)
      const mist=r*.39*alpha
      shape('dot',tank,x+sin(j*17)*r*1.83,y+cos(j*3)*r*1.97,z,mist,mist,mist,paint,'neon')
    }
    shape('floor',tank,s*.56,-5.57,-4.51,1.42,1,10.9,col,'ribbon',-.616,-s*.1)
  }
}
function board(a,p,id,t) {
  const {at,draw,shape,box,ring,glow}=a
  const col=paint[(id+1)%8],trim=paint[(id+5)%8],deck='board'+id
  draw(deck,p,ink,'metal')
  shape(deck,p,0,.214,0,1.017,.986,1.008,col,'neon')
  shape(deck,p,0,.389,0,.966,.944,.983,id%2?trim:0x22639f,'enamel')
  shape(deck,p,0,.457,0,.791,.944,.891,ink,'matte',0,0,0,'canvas')
  for(const s of sides) {
    ring(p,0,-.232,s*3.14,1.405,col,'bulb',PI/2)
    box(p,.826*s,.864,0,.31,.119,7.63,col,'neon')
    if(id===5||id===3) box(p,s*2.37,.249,-2.7,1.44,.42,5.15,trim,'enamel',-.18,-s*.33)
    for(let j=0;j<4;j++) {
      const f=(t*4+j)%4
      shape('floor',p,1.071*s+.137*sin(t*17+f),.078+.062*sin(t*21+f),-9.1-f*1.22,2.13-.36*f,1,11+f*1.32,col,'ribbon',0,0,0,'',.57)
    }
    glow(p,1.16*s,.12,-5,5+sin(t*27),col,.73)
  }
  draw('piping',at(p,0,.923,0,PI/2,0,0,1.19,1.19,1.19),trim,'neon')
}
function player(a,g,c) {
  const {at,draw,shape,box,tube,oval,ring,shade,glow}=a
  const f=g.scene,u=g.state,t=f[7],home=c.home,id=u[17],state=c.menu?0:u[16]
  const [jacket,second,jeans,skin,,accent]=outfits[id]
  const {x,y,z,ground}=c
  const flying=state===6,pogo=state===7,ride=!c.menu&&f[21]>0&&!flying&&!pogo
  const boost=!c.menu&&f[23]>0,dead=state===8
  const roll=state===5?f[14]:0,tuck=clamp(sin(roll*PI)*3.5)
  const airborne=state>=2&&state<=4||pogo
  const stride=state===1&&!ride?c.chase:0,phase=f[13]*2
  const pump=sin(phase)*stride,lean=c.menu?0:f[15],surf=ride?1-tuck:0
  const bounce=.19*sin(t*4.26)*home+(.11-.3*cos(phase*2))*stride
  const root=at(null,x,y+.36,z,0,-lean*.183,lean*.247)
  if(y-ground<52) shade(null,x,ground+(ground>.5?.282:.897),z,12,9,.831-clamp((y-ground)/42)*.47)
  const lift=ride?1.51+.24*sin(t*5):0
  if(ride) board(a,at(root,0,lift-.773,0,0,.076,lean*.136),u[18],t)
  if(pogo) {
    tube(root,0,-1,0,.47,9,0xff5966)
    tube(root,0,-5,0,.33,3,ink)
    for(let j=0;j<6;j++) ring(root,0,-2.5-.41*j,0,.74,gold,'chrome',PI/2)
    box(root,0,.15,0,4.57,.41,1.29,0x4effd3)
  }
  // Anchor the rotation at the centre of the tuck, between hip and shoulders.
  const pelvisLift=6.197+lift+.44*(boost?1:0)-.79*surf-.39*stride-(dead?2.51:0)
  const angle=roll*TAU
  const pelvis=at(root,0,mix(pelvisLift,2.78+lift-1.126*cos(angle),tuck)+bounce*.42,
    -1.13*tuck*sin(angle),angle,home*-.376+surf*1.36+.134*pump,dead?-.43:.039*home,
    1-tuck*.31,1-tuck*.387,1-tuck*.31)
  const jacketPivot=at(pelvis,0,.14+bounce*.491,0,.201*stride+.97*tuck+.59*flying+.27*surf+(dead?.75:0),
    -.32*pump-.37*surf+.177*home,-.099*home+.082*lean)
  oval(pelvis,0,.062,0,1.49,.962,1.011,jeans,'cloth')
  jacketBody(a,jacketPivot,id)
  const bag=at(jacketPivot,0,2.156,-1.48+.108*sin(phase)*stride,.053-.098*pump)
  if(flying) jetpack(a,bag,t,true)
  else pack(a,bag,second,jeans,accent)
  const head=at(jacketPivot,0,5.84-.83*tuck,.293+1.05*tuck,-.149*stride+.99*tuck-.28*flying+.061*home,
    .246*home-.83*surf+.129*pump,.075*home+.045*pump+.029*sin(t*3.49),1.073,1.048,1.068)
  heroHead(a,head,id,t,home)
  for(const s of sides) {
    const swing=pump*s,kneeDrive=airborne?(s===1?1.1:.16):0
    const thigh=at(pelvis,s*.824,0,0,-.129-.847*swing-kneeDrive-.577*surf-1.92*tuck+.431*flying+.135*flying*s,
      .117*s*home,s*(.103*home+.32*surf+.069))
    const knee=at(thigh,0,-2.63,.017,.23+.97*max(0,-cos(phase)*s)*stride+.42*max(0,-swing)
      +kneeDrive*.77+.74*airborne+1.014*surf+1.94*tuck+(.62+.326*s)*flying)
    draw('thigh',thigh,jeans,'cloth','canvas')
    box(thigh,s*.677,-1.352,0,.413,1.21,1.097,0x425891,'cloth',0,0,0,'pad')
    box(thigh,s*.886,-1.039,0,.115,.295,.936,0x637db3,'cloth')
    draw('shin',knee,jeans,'cloth','canvas')
    tube(knee,0,-2.019,0,.649,.432,0x546fa5,'cloth')
    tube(knee,0,-2.179,0,.654,.086,accent,'cloth')
    const ankle=at(knee,0,-2.497,-.052,-.092-.43*surf+.15*swing-.31*max(0,-swing)-.42*airborne,
      -.159*surf+.189*home*s,-s*.129*home)
    shoe(a,ankle,jacket,second,boost)
    if(home>.95) shade(ankle,0,-.843,.39,3.64,6.05,.96)
    const wave=s>0?home:0
    const arm=at(jacketPivot,s*1.763,3.594,0,.961*swing+.411*stride-.55*tuck-.2*home+.44*flying,
      .142*s*home,s*(.205+.234*home+1.07*surf+1.05*flying+.76*airborne)+wave*.48)
    const elbow=at(arm,0,-2.041,0,-1.21*stride-.95*tuck-.958*home-.458*airborne-.31*surf+.883*wave,0,
      s*(wave*(1.667+.127*sin(t*5))-.595*(home-wave)-.1*stride))
    draw('sleeve',arm,jacket,'cloth','canvas')
    tube(arm,0,-1.002,0,.767,.36,white,'cloth')
    tube(arm,0,-1.259,0,.737,.131,accent,'cloth')
    draw('cuff',elbow,second,'cloth','canvas')
    tube(elbow,0,-1.765,0,.52,.39,jeans,'cloth')
    tube(elbow,0,-1.937,0,.487,.08,accent,'paint')
    const wrist=at(elbow,0,-2.136,0,-.046+.159*wave,s*(1-wave)*.59,wave*(.356+.215*sin(t*5)))
    hand(a,wrist,s,skin,wave>.4)
    if(s<0&&home>.08) {
      const can=at(wrist,0,-.193,.316,.82,-.1,-.13,home,home,home)
      tube(can,0,0,0,.427,1.883,second,'enamel')
      for(const side of sides) tube(can,0,side*.912,0,.44,.11,white,'metal')
      tube(can,0,1.071,0,.335,.213,accent,'chrome')
      tube(can,0,1.268,0,.174,.203,ink,'matte')
      shape('plane',can,0,.23,.438,.526,.534,1,white,'paint',0,PI,.175,'signbolt')
    }
  }
  if(!c.menu&&f[26]>0) shape('oval',root,0,7,0,7.95,9,7.95,0x37e6ff,'bubble')
  if(!c.menu&&f[24]>0) for(const s of sides) ring(root,0,5+s,0,5.4+.64*sin(t*7),0xff2939,'neon',PI/2,true)
}

function inspector(a,root,step,run,t) {
  const {at,shape,draw,oval,tube,box,link,ring,glow,shade}=a
  const navy=0x1c3667,blue=0x3464aa,skin=0xffaa71,brown=0x4b2332
  const chest=at(root,0,6.102+abs(step)*.31+.082*sin(3*t),0,.104*run,-.138*step,.046*step)
  oval(chest,0,-.301,.04,2.621,1.244,2.067,navy)
  draw('coat',chest,blue,'cloth','canvas')
  draw('belt',chest,ink,'hair')
  box(chest,0,.339,2.48,1.154,.873,.281,gold,'chrome')
  box(chest,0,.339,2.639,.787,.511,.092,0x966025,'metal')
  box(chest,0,.339,2.704,.589,.304,.052,gold,'enamel')
  box(chest,0,2.894,2.19,.637,2.719,.29,navy,'cloth',-.257)
  box(chest,0,4.079,1.817,.71,.699,.398,0x142b54,'cloth',-.3,0,.778)
  for(const s of sides) {
    box(chest,1.846*s,4.468,.39,1.814,.305,1.637,navy,'cloth',0,0,-.263*s)
    for(const i of [0,1]) box(chest,(2.107+i*.29)*s,4.602-i*.08,.441,.183,.127,1.579,gold,'enamel',0,0,-.27*s)
    box(chest,.877*s,4.276,1.513,1.59,.613,.721,0xaccde9,'cloth',0,s*.43,s*.449)
    box(chest,1.526*s,2.473,1.98,1.544,1.232,.294,0x245098,'cloth',-.201,s*.46)
    box(chest,1.519*s,2.802,2.018,1.642,.363,.358,navy,'cloth',-.208,s*.48)
    oval(chest,1.514*s,2.749,2.222,.106,.112,.082,gold,'chrome')
  }
  const badge=at(chest,-1.328,3.44,1.837,-.182,-.412)
  tube(badge,0,0,.131,.527,.243,gold,'chrome',PI/2)
  ring(badge,0,0,.273,.463,0xffde59,'enamel',0,true)
  oval(badge,0,-.013,.301,.221,.276,.07,white,'metal')
  const face=at(chest,0,6.516,.4,-.047,-.13+.091*step,.069)
  draw('jaw',face,skin,'skin')
  oval(face,0,.286,-.668,1.961,1.543,1.421,brown,'hair')
  oval(face,0,-.483,-1.117,1.623,.941,.91,brown,'hair')
  oval(face,.052,-1.43,1.886,.519,.168,.073,0x672435,'skin',0,0,-.061)
  for(const s of sides) {
    oval(face,2.021*s,-.2,.155,.393,.526,.367,skin,'skin')
    oval(face,s*1.865,.322,.229,.233,.741,.408,brown,'hair')
    const eye=at(face,.729*s,.072,1.772,0,s*.304,-.132*s)
    oval(eye,0,0,0,.549,.588,.237,white,'skin')
    oval(eye,-.106,-.026,.207,.261,.368,.121,ink,'hair')
    oval(eye,-.153,.144,.328,.079,.104,.032,white,'neon')
    shape('brow',eye,0,.424,.162,1.32,1.32,1,brown,'hair',0,0,s*.435)
    const side=at(face,0,-.841,2.016,.025,0,s<0?PI:0)
    draw('moustache',side,brown,'hair')
    const thigh=at(chest,1.221*s,-.398,0,-.139-s*.772*step,0,.095*s,1.307,.985,1.278)
    draw('thigh',thigh,navy,'cloth')
    const knee=at(thigh,0,-2.534,0,.209+.764*max(0,-s*step))
    shape('shin',knee,0,0,0,1.097,.962,1.06,navy,'cloth')
    const foot=at(knee,0,-2.226,0,-.159-.264*s*step,.15*s,-.085*s,1.014,1.152,1.082)
    shoe(a,foot,ink,0x273452,false,true)
    const arm=at(chest,s*2.47,3.864,.03,.184+.844*s*step,0,s*.295,1.344,1.241,1.318)
    draw('sleeve',arm,blue,'cloth')
    tube(arm,0,-1.695,0,.723,.353,navy,'cloth')
    tube(arm,0,-1.625,0,.737,.09,gold,'enamel')
    const elbow=at(arm,0,-2.03,0,-.677-.371*run+.145*s,0,-s*.228)
    draw('cuff',elbow,blue,'cloth')
    tube(elbow,0,-1.722,0,.561,.451,navy,'cloth')
    const wrist=at(elbow,0,-2.137,.052,.386,0,0,1.244,1.218,1.274)
    hand(a,wrist,s,skin)
    if(s===1) {
      const light=at(wrist,0,-.272,.207,.374-.269*step,.153)
      tube(light,0,0,0,.329,2.87,ink,'metal',PI/2)
      tube(light,0,0,1.34,.644,.752,navy,'metal',PI/2)
      tube(light,0,0,1.74,.528,.16,0xffdb75,'bulb',PI/2)
      glow(light,0,0,1.8,2.86,0xffd773,.45)
    }
  }
  oval(face,0,-.408,2.08,.659,.477,.645,0xff8551,'skin')
  const cap=at(face,0,1.194,-.04,-.02)
  draw('peak',cap,navy,'cloth','canvas')
  tube(cap,0,.093,0,2.211,.534,ink,'cloth')
  tube(cap,0,.251,0,2.34,.122,gold,'metal')
  shape('visor',cap,0,-.083,1.639,1.199,1.104,1.49,ink,'enamel',.174,PI)
  tube(cap,0,.88,2.399,.512,.234,gold,'chrome',PI/2)
  ring(cap,0,.88,2.522,.39,0xffefac,'enamel',0,true)
  shade(root,0,.55,0,14,10,.94)
}
function hound(a,root,t,run,phase) {
  const {at,shape,draw,oval,box,tube,ring,shade}=a
  const brown=0x9f4425,cream=0xffefd0
  const step=sin(phase)*run
  const body=at(root,0,3.232+abs(step)*.415,0,.184*step)
  draw('hound',body,white,'cloth','fur')
  draw('tail',at(body,0,.476,-2.457,-.088,.56*sin(t*8)),brown,'cloth')
  for(const s of sides) for(const k of sides) {
    const swing=run*sin(phase+s*.49+(k<0?PI:0))
    const thigh=at(body,s*.912,-.48,k*1.691,-k*.128-.852*swing,0,s*.079)
    shape('pawLeg',thigh,0,0,0,k<0?1.34:1,1,k<0?1.29:1,k===s?brown:cream,'cloth')
    const leg=at(thigh,0,-1.29,-.079,k*.252+.931*max(0,-swing))
    shape('pawLeg',leg,0,0,0,.731,.742,.736,cream,'cloth')
    const paw=at(leg,0,-1.039,.189,-k*.127+.26*swing)
    oval(paw,0,-.06,0,.584,.451,.847,cream,'cloth')
    for(let j=-1;j<=1;j++) oval(paw,j*.284,-.087,.452,.234,.288,.427,white,'cloth',0,0,0,'dot')
  }
  const collar=at(body,0,1.186,2.14,-.297)
  tube(collar,0,0,0,1.622,.813,0xf3233c,'enamel')
  tube(collar,0,-.317,0,1.637,.093,0xff973a,'enamel')
  for(let i=0;i<11;i++) {
    const a=i*TAU/11
    oval(collar,1.607*sin(a),0,1.607*cos(a),.148,.151,.147,gold,'chrome',0,0,0,'dot')
  }
  ring(collar,0,-.485,1.78,.284,gold,'chrome')
  tube(collar,0,-.856,1.991,.337,.189,0xffce37,'enamel',PI/2)
  const face=at(body,0,2.464,2.658,.012+.094*step,-.286+.09*sin(t*2),-.151+.094*sin(t*3))
  draw('houndFace',face,cream,'cloth')
  oval(face,-.861,.373,.79,.817,1.009,.686,brown,'cloth',0,-.32,-.112)
  for(const s of sides) {
    shape('ear',face,1.571*s,.817,.033,1.02,1,.99,brown,'hair',.331+step*.468,s*.314,s*.584+step*.31)
    const eye=at(face,s*.68,.134,1.38,0,s*.359)
    oval(eye,0,.012,0,.397,.501,.169,white,'skin')
    oval(eye,.023,.045,.129,.31,.422,.145,0x221629,'hair')
    oval(eye,-.049,.211,.253,.107,.113,.047,white,'neon')
    oval(face,s*.653,.82,1.214,.259,.123,.148,s<0?0xffd092:brown,'cloth',0,0,-s*.19)
  }
  oval(face,0,-.97,1.242,.937,.677,.588,0x461c2b,'hair')
  oval(face,0,-1.339,1.821,.461,.58,.241,0xff5064,'skin',-.23)
  box(face,-.013,-1.393,2.055,.028,.472,.039,0xaa2b4f,'skin',-.192)
  for(const s of sides) {
    box(face,s*.45,-.527,1.641,1.178,1.03,1.12,cream,'skin',.074,.216*s,.11*s,'pad')
    for(let j=0;j<3;j++) oval(face,s*(.429+j*.151),-.541+.114*(j%2),2.193-.076*j,.053,.048,.061,0x744838,'hair',0,0,0,'dot')
  }
  box(face,0,-.219,2.166,1.122,.677,.574,0x211a2e,'hair',.037,0,0,'pad')
  oval(face,-.153,-.089,2.436,.212,.057,.035,0x9b9bb2,'glass')
  shade(root,0,.542,0,8.61,12.5,.97)
}
function chaseTeam(a,g,c) {
  const h=g.scene
  if(!c.menu&&!g.state[34]) return
  const home=c.home,run=c.chase,t=h[7],phase=h[13]*2+1.15
  const x=c.menu?0:-h[30],y=c.menu?0:h[31],z=c.menu?-12:g.state[16]===8?h[10]-8:h[32]-2*home
  const size=1-home*(.036+c.narrow*.299),pupSize=1.146-.401*home*c.narrow
  const gap=home*(11.98-5.25*c.narrow)
  inspector(a,a.at(null,x+gap+run*6.712,y+.37,z,0,-.323*home,0,size,size,size),sin(phase)*run,run,t)
  hound(a,a.at(null,x-gap-run*5.627,y+.37,z+5.941,0,home*(1.01-.359*c.narrow),0,pupSize,pupSize,pupSize),t,run,phase)
}

function collectible(a,k,v,x,y,z,t,sky) {
  const {at,shape,box,tube,link,ring,shade,glow}=a,spin=t*3.43+z*.015
  const p=at(null,x,y+.197*sin(spin),z,0,k===0?.991*sin(spin):.48*sin(spin))
  if(!sky) shade(null,x,y>=33&&y<37?28.22:.897,z,6,4,.351)
  if(k===0) {
    shape('coin',p,0,0,0,2.394,2.394,2.47,white,'coin',0,0,PI,'coin')
    for(const s of sides) {
      ring(p,0,0,s*.393,2.249,0xffb923,'coin',0,true)
    }
    glow(null,x,y,z,8.82,0xffa813,.27)
    const sparkle=clamp(6*cos(spin*1.67)-5)
    if(sparkle) glow(null,x+1.55,y+1.7,z-.686,4.81,white,sparkle,spin,'spark')
    return
  }
  glow(null,x,y,z,18,0xffbf29,.62)
  for(const s of sides) glow(null,x+cos(spin)*4.25*s,y+sin(spin)*4.25*s,z,5,white,.93,spin,'spark')
  if(k===1) {
    const key=at(p,0,0,0,0,0,-.667)
    ring(key,0,1.75,0,1.66,0x22faff,'neon')
    box(key,0,-1.925,0,1.079,4.74,1.039,0x23eaff,'enamel')
    for(const j of [-1.8,-3.52]) box(key,.68,j,0,2.091,.768,.991,0x3ffbff,'enamel')
  } else if(k===2) {
    for(const s of sides) {
      tube(p,2.038*s,.28,0,1.012,5.41,0xff2741)
      tube(p,2.038*s,2.492,0,1.054,1.549,0xc2e9ff,'chrome')
    }
    link(p,[-1.91,-2.155,0],[1.91,-2.155,0],1.187,0xff2543)
  } else if(k===4) {
    for(const s of sides) shoe(a,at(p,s*1.541,0,0,PI+s*.32,.266*s,0,1.28,1.78,1.38),gold,ink,true)
  } else if(k===5) jetpack(a,at(p,0,0,0,0,0,0,1.57,1.57,1.57),t,false)
  else if(k===6) {
    tube(p,0,0,0,.64,9,gold)
    for(const j of [-1.774,3.58]) box(p,0,j,0,4.864,.856,1.183,0x2eeffd)
    for(let j=0;j<4;j++) ring(p,0,-2.3-j*.55,0,.81,0xff4c42,'metal',PI/2)
  } else if(k===8) {
    shape('oval',p,0,0,0,4.524,4.524,4.524,0x36faff,'bubble')
    ring(p,0,0,0,3.511,0x56deff,'neon')
  } else {
    const label=k===3?'2×':k===10?String.fromCharCode(v):k===11?'+T':'?'
    box(p,0,0,0,6.83,6.83,4,k===9?0xb044ff:gold,'enamel')
    shape('plane',p,0,0,-2.04,5.31,5.31,1,white,'neon',0,0,0,'sign'+label)
  }
}
