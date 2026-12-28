import { createMeshes, createTextures, drawScene, palettes } from './models.js'

const { sin, cos, tan, PI, max, min, hypot } = Math
const mix=(a,b,k)=>a+(b-a)*k
const saturate=x=>max(0,min(1,x))
const rgb = c=>[(c>>16&255)/255,(c>>8&255)/255,(c&255)/255]
const unit=([x,y,z])=>{const r=hypot(x,y,z);return [x/r,y/r,z/r]}
const cross=([a,b,c],[x,y,z])=>[b*z-c*y,c*x-a*z,a*y-b*x]
const dot=([a,b,c],[x,y,z])=>a*x+b*y+c*z
function mul(a,b,out) {
  for(let i=0;i<16;i+=4) {
    const x=b[i],y=b[i+1],z=b[i+2],w=b[i+3]
    for(let j=0;j<4;j++) out[i+j]=a[j]*x+a[j+4]*y+a[j+8]*z+a[j+12]*w
  }
  return out
}
// Left-handed view: +Z follows the run and +X follows a right swipe.
function lookAt(eye,target,bank=0) {
  const f=unit(target.map((v,i)=>v-eye[i])),r=unit(cross([0,1,0],f)),up=cross(f,r)
  const x=r.map((v,i)=>v*cos(bank)+up[i]*sin(bank)), y=cross(f,x)
  return [x[0],y[0],f[0],0,x[1],y[1],f[1],0,x[2],y[2],f[2],0,-dot(eye,x),-dot(eye,y),-dot(eye,f),1]
}
function projection(fov,aspect,near=.5,far=2400) {
  const s=1/tan(fov/2)
  return [s/aspect,0,0,0,0,s,0,0,0,0,(far+near)/(far-near),1,0,0,-2*near*far/(far-near),0]
}

function camera(game,aspect) {
  const h=game.scene, screen=game.state[35], menu=screen===0||screen>=7
  const progress=menu?0:saturate(1-h[19]/.45)
  const chase=1-(1-progress)**3, home=1-chase
  const narrow=saturate((.95-aspect)/.52)
  const z=menu?0:h[10], x=menu?0:h[8], ground=menu?0:h[12]
  const y=menu?0:h[9]
  const introAngle=.066+(PI-.066)*chase
  const radius=menu?36+narrow*2:mix(36+narrow*2,z-h[2]+14+narrow*15,chase)
  // Keep the orbit between the retaining walls. A circular arc at chase
  // distance would take the camera straight through the trees at the sides.
  const orbitX=sin(introAngle)*mix(radius,23,sin(PI*chase)**2)
  const shake=h[5]*chase
  const eye=[orbitX+h[0]*chase+sin(h[7]*101)*shake,
    mix(10.28,max(h[1]-4,ground+24,y+12)+narrow*4,chase)+shake*sin(h[7]*149),
    z+cos(introAngle)*radius]
  const fov=mix(46,53+narrow*12+saturate((h[20]-140)/110)*4,chase)*PI/180
  // Frame the runner's feet just above the HUD and keep the horizon stable
  // while the simulation camera follows the height of ramps and jumps.
  const tilt=.229-narrow*.096
  const aim=[x*home+chase*(h[0]*.79+x*.09),mix(6.11,eye[1]-tan(tilt)*radius,chase**3),z]
  const view=lookAt(eye,aim,-h[15]*.045*chase)
  const vp=mul(projection(fov,aspect),view,new Float32Array(16))
  const bend=[h[3]*chase,h[4]*chase]
  const sun=unit([mix(-.47,-.55,chase),.88,mix(.71,-.48,chase)])
  const focus=[x,ground+10,z+chase*52]
  const lightView=lookAt(focus.map((v,i)=>v+sun[i]*245),focus)
  const size=mix(56,129,chase)
  const light=mul([1/size,0,0,0,0,1/size,0,0,0,0,1/245,0,0,0,-1,1],lightView,new Float32Array(16))
  return {vp,bend,eye,sun,light,home,chase,menu,z,narrow,flash:menu?0:h[6]}
}

const geometry=`
layout(location=0) in vec3 aPos;
layout(location=1) in vec3 aNormal;
layout(location=2) in vec2 aUV;
layout(location=3) in vec3 aColor;
layout(location=4) in mat4 uModel;
layout(location=8) in vec4 aTint;
uniform mat4 uViewProjection, uLight;
uniform vec3 uCamPos;
uniform vec2 uBend;
uniform bool uApplyBend;
vec3 position() {
  vec4 worldPos = uModel * vec4(aPos,1.);
  float d = max(0.,worldPos.z-uCamPos.z);
  if(uApplyBend) worldPos.xy += uBend*d*d;
  return worldPos.xyz;
}`
const vertex=`#version 300 es
precision highp float;
${geometry}
out vec3 vNormal,vView,vLight;
out vec2 vUV;
out vec4 vTint;
void main(){
  vec3 p=position();
  gl_Position=uViewProjection*vec4(p,1.);
  vLight=(uLight*vec4(p,1.)).xyz*.5+.5;
  vUV=aUV;
  vTint=aTint*vec4(aColor,1.);
  vView=uCamPos-p;
  vec3 n=transpose(inverse(mat3(uModel)))*aNormal;
  if(uApplyBend) n.z-=dot(n.xy,uBend)*2.*max(0.,p.z-uCamPos.z);
  vNormal=normalize(n);
}`
const fragmentHead=`#version 300 es
precision highp float;
in vec3 vNormal,vView,vLight;
in vec2 vUV;
in vec4 vTint;
out vec4 pixel;
uniform vec3 uHorizon,uSky,uSun,uFill;
uniform int uMode;
float fog(float d) { return smoothstep(46.,635.,d); }
`
const lit=fragmentHead+`
uniform highp sampler2DShadow uShadow;
uniform sampler2D uPaint;
uniform float uShininess,uSpecStrength,uRim,uFlash;
float visibility(float nl) {
  float border=max(abs(vLight.x-.5),abs(vLight.y-.5));
  if(border>.495) return 1.;
  float bias=.00067+.002*(1.-max(nl,0.));
  float lit=0.;
  for(int i=0;i<4;i++){
    vec2 off=(vec2(i%2,i/2)-.5)*.00113;
    lit+=texture(uShadow,vec3(vLight.xy+off,vLight.z-bias));
  }
  return mix(lit*.25,1.,smoothstep(.38,.495,border));
}
void main(){
  vec3 n=normalize(vNormal), v=normalize(vView);
  float depth=length(vView);
  if(uMode==1){
    vec3 ray=-v;
    float elevation=clamp(ray.y*2.75,0.,1.);
    vec3 blue=mix(uHorizon,uSky,pow(elevation,.72));
    vec3 solar=normalize(vec3(.27,.178,sign(-uSun.z)));
    float sun=max(0.,dot(ray,solar));
    blue+=vec3(1.,.76,.33)*(.44*pow(sun,17.)+.32*pow(sun,180.));
    pixel=vec4(mix(blue,vec3(1.,1.,.87),smoothstep(.996,.997,sun)),1.);
    return;
  }
  vec3 base=texture(uPaint,vUV).rgb*vTint.rgb;
  float ndl=dot(n,uSun);
  float light=clamp(.56*ndl+.49,0.,1.);
  float sh=(uMode==2 || ndl<.02)?1.:visibility(ndl);
  float wrap=mix(.23,1.,sh)*(.78*light+.22*smoothstep(.48,.62,light));
  vec3 hemi=mix(vec3(.58,.46,.53),vec3(.54,.67,.84),.5+.5*n.y);
  vec3 rgb=base*(hemi*uFill+vec3(.62,.54,.365)*wrap);
  float rim=pow(1.-clamp(dot(n,v),0.,1.),3.)*smoothstep(-.64,.65,n.y+.45*ndl);
  float spec=pow(max(0.,dot(n,normalize(v+uSun))),uShininess);
  rgb+=uRim*rim*vec3(.91,.96,1.)+uSpecStrength*sh*spec*vec3(1.,.94,.78);
  if(uMode==2) rgb=mix(uHorizon,vec3(1.),.38+.62*smoothstep(-.87,.48,n.y));
  if(uMode==3) rgb=base*1.12+vec3(.14,.09,.025);
  if(uMode==4) rgb=base*(.9+.31*light)+vec3(.24,.19,.03)*spec;
  if(uMode!=2) rgb=mix(rgb,uHorizon,fog(depth));
  pixel=vec4(mix(rgb,vec3(1.),uFlash),1.);
}`
const translucent=fragmentHead+`
void main() {
  vec2 p=abs(2.*vUV-1.);
  float r=dot(p,p);
  float a=(1.-fog(length(vView)))*vTint.a;
  if(uMode==5) a*=1.-smoothstep(.05,1.,r);
  if(uMode==6) a*=pow(max(0.,1.-r),3.);
  if(uMode==7) a*=pow(1.-vUV.y,2.);
  if(uMode==8) a*=.05+.85*pow(1.-abs(dot(normalize(vNormal),normalize(vView))),2.);
  if(uMode==9) a*=max(0.,1.-sqrt(p.x)-sqrt(p.y));
  if(uMode==10) a*=max(0.,1.-p.x)*(1.-vUV.y);
  pixel=vec4(vTint.rgb,a);
}`

// mode, gloss exponent, specular, rim
const materials={
  matte:[0,19,.05,.12], cloth:[0,25,.07,.26], enamel:[0,42,.32,.28],
  metal:[0,56,.54,.18], glass:[0,92,.58,.23], rock:[0,25,.02,0],
  sky:[1], cloud:[2], lamp:[3], money:[4,32,.65,.3],
  shade:[5],glow:[6],beam:[7],bubble:[8],spark:[9],trail:[10]
}
function program(gl,vs,fs) {
  const p=gl.createProgram()
  for(const [kind,source] of [[gl.VERTEX_SHADER,vs],[gl.FRAGMENT_SHADER,fs]]) {
    const s=gl.createShader(kind)
    gl.shaderSource(s,source)
    gl.compileShader(s)
    if(!gl.getShaderParameter(s,gl.COMPILE_STATUS)) throw Error(gl.getShaderInfoLog(s))
    gl.attachShader(p,s)
    gl.deleteShader(s)
  }
  gl.linkProgram(p)
  if(!gl.getProgramParameter(p,gl.LINK_STATUS)) throw Error(gl.getProgramInfoLog(p))
  const loc={}
  for(let i=0;i<gl.getProgramParameter(p,gl.ACTIVE_UNIFORMS);i++) {
    const {name}=gl.getActiveUniform(p,i)
    loc[name]=gl.getUniformLocation(p,name)
  }
  return {p,loc}
}
function paintLibrary(gl) {
  const ext=gl.getExtension('EXT_texture_filter_anisotropic')
  const textures={}
  function upload(name,image) {
    const tex=textures[name]=gl.createTexture()
    gl.bindTexture(gl.TEXTURE_2D,tex)
    gl.texImage2D(gl.TEXTURE_2D,0,gl.RGBA,gl.RGBA,gl.UNSIGNED_BYTE,image)
    gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_MIN_FILTER,gl.LINEAR_MIPMAP_LINEAR)
    if(ext) gl.texParameterf(gl.TEXTURE_2D,ext.TEXTURE_MAX_ANISOTROPY_EXT,Math.min(8,gl.getParameter(ext.MAX_TEXTURE_MAX_ANISOTROPY_EXT)))
    gl.generateMipmap(gl.TEXTURE_2D)
    return tex
  }
  for(const [name,image] of Object.entries(createTextures())) upload(name,image)
  upload('white',new ImageData(new Uint8ClampedArray([255,255,255,255]),1,1))
  return name=>{
    if(textures[name]) return textures[name]
    const canvas=document.createElement('canvas')
    canvas.width=canvas.height=128
    const c=canvas.getContext('2d')
    c.fillStyle='#17305a'; c.fillRect(0,0,128,128)
    c.fillStyle='#fff36d';c.font='900 94px Arial';c.textAlign='center'
    c.fillText(name,64,98,118)
    return upload(name,canvas)
  }
}
function shadowTarget(gl,size) {
  const fbo=gl.createFramebuffer(),map=gl.createTexture()
  gl.bindTexture(gl.TEXTURE_2D,map)
  gl.texStorage2D(gl.TEXTURE_2D,1,gl.DEPTH_COMPONENT24,size,size)
  gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_COMPARE_MODE,gl.COMPARE_REF_TO_TEXTURE)
  gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_MIN_FILTER,gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_MAG_FILTER,gl.LINEAR)
  gl.bindFramebuffer(gl.FRAMEBUFFER,fbo)
  gl.framebufferTexture2D(gl.FRAMEBUFFER,gl.DEPTH_ATTACHMENT,gl.TEXTURE_2D,map,0)
  gl.drawBuffers([gl.NONE])
  gl.readBuffer(gl.NONE)
  if(gl.checkFramebufferStatus(gl.FRAMEBUFFER)!==gl.FRAMEBUFFER_COMPLETE) throw Error('WebGL2 shadow target incomplete')
  gl.bindFramebuffer(gl.FRAMEBUFFER,null)
  return {map,fbo,size}
}

export function renderer(gl) {
  const main=program(gl,vertex,lit), effects=program(gl,vertex,translucent)
  const shadow=program(gl,`#version 300 es
    precision highp float;
    ${geometry}
    void main(){gl_Position=uLight*vec4(position(),1.);}`,
    '#version 300 es\nprecision highp float;void main(){}')
  const target=shadowTarget(gl,1536)
  const texture=paintLibrary(gl)
  const shapes={}
  function buffer(type,source) {
    const b=gl.createBuffer()
    gl.bindBuffer(type,b)
    gl.bufferData(type,source,gl.STATIC_DRAW)
    return b
  }
  for(const [key,m] of Object.entries(createMeshes())) {
    shapes[key]={v:buffer(gl.ARRAY_BUFFER,new Float32Array(m.vertices)),
      i:buffer(gl.ELEMENT_ARRAY_BUFFER,new Uint16Array(m.indices)),size:m.indices.length}
  }
  const batches=new Map(), matrices=[]
  let cursor=0
  function matrix() {
    const i=cursor++
    return matrices[i]??(matrices[i]=new Float32Array(16))
  }
  // Scratch transforms come from a resettable frame pool. Scales are local.
  function at(parent,x=0,y=0,z=0,rx=0,ry=0,rz=0,sx=1,sy=1,sz=1) {
    const m=matrix()
    const a=cos(rx),b=sin(rx),c=cos(ry),d=sin(ry),e=cos(rz),f=sin(rz)
    m[0]=(c*e+d*b*f)*sx; m[1]=a*f*sx; m[2]=(c*b*f-d*e)*sx; m[3]=0
    m[4]=(d*b*e-c*f)*sy; m[5]=a*e*sy; m[6]=(c*b*e+d*f)*sy; m[7]=0
    m[8]=d*a*sz; m[9]=-b*sz; m[10]=c*a*sz; m[11]=0
    m[12]=x;m[13]=y;m[14]=z;m[15]=1
    return parent?mul(parent,m,m):m
  }
  function batch(mesh,material,name,bend) {
    const {v,i,size}=shapes[mesh],vao=gl.createVertexArray()
    gl.bindVertexArray(vao)
    gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER,i)
    gl.bindBuffer(gl.ARRAY_BUFFER,v)
    for(const [loc,n,off] of [[0,3,0],[1,3,12],[2,2,24],[3,3,32]]) {
      gl.enableVertexAttribArray(loc)
      gl.vertexAttribPointer(loc,n,gl.FLOAT,false,44,off)
    }
    const instances=gl.createBuffer()
    gl.bindBuffer(gl.ARRAY_BUFFER,instances)
    for(let i=0;i<5;i++) {
      gl.enableVertexAttribArray(4+i)
      gl.vertexAttribPointer(4+i,4,gl.FLOAT,false,80,i*16)
      gl.vertexAttribDivisor(4+i,1)
    }
    gl.bindVertexArray(null)
    const [mode,shine=1,spec=0,rim=0]=materials[material]
    const cast=mode===0 && !['floor','panel','plane'].includes(mesh)
    return {size,vao,instances,cast,mode,shine,spec,rim,bend,tex:texture(name),data:new Float32Array(20*16),count:0}
  }
  function draw(mesh,m,color=0xffffff,mat='matte',name='white',alpha=1,bend=true) {
    const key=mesh+'|'+mat+'|'+name+'|'+bend
    let b=batches.get(key)
    if(!b) { b=batch(mesh,mat,name,bend);batches.set(key,b) }
    const i=b.count++*20
    if(i===b.data.length) {
      const bigger=new Float32Array(i*2)
      bigger.set(b.data);b.data=bigger
    }
    b.data.set(m,i)
    b.data[i+16]=(color>>16&255)/255;b.data[i+17]=(color>>8&255)/255
    b.data[i+18]=(color&255)/255;b.data[i+19]=alpha
  }
  function pass(program,c,palette) {
    const {p,loc:l}=program
    gl.useProgram(p)
    gl.uniformMatrix4fv(l.uLight,false,c.light)
    gl.uniform3fv(l.uCamPos,c.eye)
    gl.uniform2fv(l.uBend,c.bend)
    if(program!==shadow) gl.uniformMatrix4fv(l.uViewProjection,false,c.vp)
    if(program===main) {
      gl.uniform3fv(l.uHorizon,rgb(palette.horizon))
      gl.uniform3fv(l.uSky,rgb(palette.sky))
      gl.uniform3fv(l.uFill,rgb(palette.fill))
      gl.uniform3fv(l.uSun,c.sun)
      gl.uniform1f(l.uFlash,c.flash)
      gl.activeTexture(gl.TEXTURE1)
      gl.bindTexture(gl.TEXTURE_2D,target.map)
      gl.uniform1i(l.uShadow,1)
      gl.activeTexture(gl.TEXTURE0)
      gl.uniform1i(l.uPaint,0)
    }
    for(const b of batches.values()) {
      if(!b.count || (program===shadow?!b.cast:program===main?b.mode>=5:b.mode<5)) continue
      gl.bindVertexArray(b.vao)
      gl.uniform1i(l.uApplyBend,b.bend)
      if(program!==shadow) gl.uniform1i(l.uMode,b.mode)
      if(program===main) {
        gl.uniform1f(l.uShininess,b.shine);gl.uniform1f(l.uSpecStrength,b.spec)
        gl.uniform1f(l.uRim,b.rim)
        gl.bindTexture(gl.TEXTURE_2D,b.tex)
      }
      if(program===effects) gl.blendFunc(gl.SRC_ALPHA,b.mode===5?gl.ONE_MINUS_SRC_ALPHA:gl.ONE)
      gl.drawElementsInstanced(gl.TRIANGLES,b.size,gl.UNSIGNED_SHORT,0,b.count)
    }
  }
  gl.enable(gl.DEPTH_TEST)
  gl.depthFunc(gl.LEQUAL)
  const api={at,draw}
  return game=>{
    const w=gl.drawingBufferWidth,h=gl.drawingBufferHeight
    const c=camera(game,w/h),palette=palettes[game.state[36]]||palettes[0]
    cursor=0
    for(const b of batches.values()) b.count=0
    drawScene(api,game,c,palette)
    for(const b of batches.values()) if(b.count) {
      gl.bindBuffer(gl.ARRAY_BUFFER,b.instances)
      gl.bufferData(gl.ARRAY_BUFFER,b.data,gl.STREAM_DRAW,0,b.count*20)
    }
    gl.bindFramebuffer(gl.FRAMEBUFFER,target.fbo)
    gl.viewport(0,0,target.size,target.size)
    gl.clear(gl.DEPTH_BUFFER_BIT)
    pass(shadow,c,palette)
    gl.bindFramebuffer(gl.FRAMEBUFFER,null)
    gl.viewport(0,0,w,h)
    gl.clear(gl.COLOR_BUFFER_BIT|gl.DEPTH_BUFFER_BIT)
    pass(main,c,palette)
    gl.enable(gl.BLEND)
    gl.depthMask(false)
    pass(effects,c,palette)
    gl.depthMask(true)
    gl.disable(gl.BLEND)
    gl.bindVertexArray(null)
  }
}
