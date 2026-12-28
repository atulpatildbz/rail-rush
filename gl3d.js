// Rail Rush • Three.js rendering only. The simulation owns the camera follow,
// visual state, timestamps and positions. +Z is forward; in a right-handed
// camera looking down +Z, swiping right goes toward -X.
import * as THREE from './vendor/three.module.js'
import { createModels, palettes, drawScene } from './models.js'

const { sin, cos, PI, max, min, tan } = Math
const mix = (a,b,t) => a+(b-a)*t
const clamp = t => max(0,min(1,t))
const uniform = value => ({value})
const color = v => new THREE.Color(v)

function frameView(camera,game,aspect) {
  const h=game.scene, screen=game.state[35], menu=screen===0||screen>=7
  const home=menu?1:clamp(h[19]/.45)**2.4, chase=1-home
  const narrow=clamp((1-aspect)/.57)
  const z=menu?0:h[10], x=menu?0:-h[8], ground=menu?0:h[12], y=menu?0:h[9]
  const speed=clamp((h[20]-140)/110)*chase
  const angle=.046+(PI-.046)*chase
  const distance=mix(41.18+narrow*5.75,z-h[2]+14+narrow*16,chase)
  const shake=h[5]*chase
  const eye=[
    sin(angle)*mix(distance,18,sin(PI*chase)**2)-h[0]*chase+sin(h[7]*101)*shake,
    mix(9.71,max(h[1]-5,ground+23,y+12)+narrow*4,chase)+shake*sin(h[7]*149),
    z+cos(angle)*distance
  ]
  const tilt=.222-narrow*.092
  camera.aspect=aspect
  camera.fov=mix(44,52+narrow*13+speed*4,chase)
  camera.updateProjectionMatrix()
  camera.position.set(...eye)
  camera.lookAt(x*home+chase*(-h[0]*.78+x*.1),mix(7.24,eye[1]-tan(tilt)*distance,chase**3),z)
  camera.rotateZ(h[15]*.042*chase)
  return {eye,x,y,z,ground,home,chase,narrow,menu,speed}
}

// Both passes evaluate the identical deformation *after* instancing. Reuse
// this world position for shadow lookup, fog, view vectors and projection.
const bendVertex = `
  vec4 wp = vec4(transformed,1.);
  #ifdef USE_INSTANCING
    wp = instanceMatrix * wp;
  #endif
  wp = modelMatrix * wp;
  float bendD = max(0.,wp.z-uCamZ);
  wp.xy += uBend * bendD * bendD;
  vec4 worldPosition = wp;
  vec4 mvPosition = viewMatrix * wp;
  gl_Position = projectionMatrix * mvPosition;
  #ifdef STANDARD
    vec3 nWorld = transpose(mat3(viewMatrix)) * transformedNormal;
    nWorld.z -= 2. * bendD * dot(nWorld.xy,uBend);
    transformedNormal = normalize(mat3(viewMatrix) * nWorld);
    vNormal = transformedNormal;
  #endif
`
function bend(shader,shared) {
  Object.assign(shader.uniforms,shared)
  shader.vertexShader='uniform vec2 uBend; uniform float uCamZ;\n'+shader.vertexShader
    .replace('#include <project_vertex>',bendVertex)
    .replace('#include <worldpos_vertex>','')
}

// Fresnel is limited to the bright side of the silhouette. Preserve rich
// colors on the unlit side, including in the shadows of adjacent carriages.
function lightPaint(shader,shared,style) {
  bend(shader,shared)
  if(style.windows) {
    // The blue passenger windows share a UV atlas with the painted doors.
    // Give just the glass its own specular response to the captured sky.
    shader.fragmentShader=shader.fragmentShader.replace('#include <metalnessmap_fragment>',`
      #include <metalnessmap_fragment>
      float glassBand=step(.57,vMapUv.y)*step(vMapUv.y,.856)
        *smoothstep(.015,.089,diffuseColor.b-diffuseColor.r);
      roughnessFactor=mix(roughnessFactor,.16,glassBand);
      metalnessFactor=mix(metalnessFactor,.32,glassBand);
    `)
  }
  shader.uniforms.uEdge=uniform(style.edge??.1)
  shader.uniforms.uGlow=uniform(style.glow??0)
  shader.fragmentShader=`
    uniform vec3 uRimColor, uShadowTint;
    uniform float uRimStrength, uEdge, uGlow;
  `+shader.fragmentShader.replace('#include <opaque_fragment>',`
    vec3 wn = transpose(mat3(viewMatrix)) * normal;
    float falloff = pow(1. - saturate(dot(normal,geometryViewDir)),3.);
    float rim = falloff * smoothstep(-.3,.84,wn.y-.42*wn.x);
    float shadow = 1. - saturate(dot(reflectedLight.directDiffuse,vec3(1.8)));
    outgoingLight += shadow * diffuseColor.rgb * uShadowTint;
    outgoingLight += uRimColor * (uRimStrength * uEdge * rim);
    outgoingLight += uGlow * diffuseColor.rgb;
    #include <opaque_fragment>
  `)
}

const styles={
  stone:{roughness:.96,edge:.015,cast:false},
  ground:{roughness:.92,edge:0,cast:false},
  matte:{roughness:.8,edge:.06},
  wood:{roughness:.9,edge:.02},
  cloth:{roughness:.86,edge:.236},
  skin:{roughness:.73,edge:.36,glow:.029},
  hair:{roughness:.57,edge:.21},
  enamel:{roughness:.34,metalness:.14,edge:.32},
  chrome:{roughness:.28,metalness:.72,edge:.2},
  metal:{roughness:.45,metalness:.51,edge:.12},
  glass:{roughness:.16,metalness:.29,edge:.22,cast:false},
  paint:{roughness:.52,metalness:.12,edge:.11},
  coach:{roughness:.49,metalness:.16,edge:.12,windows:true},
  leaf:{roughness:.92,edge:.12,glow:.08},
  coin:{roughness:.31,metalness:.63,glow:.64,edge:.69,cast:false},
  bulb:{roughness:.42,glow:3.5,edge:0,cast:false},
  neon:{roughness:.41,glow:1.42,edge:.3,cast:false},
  far:{roughness:1,edge:0,cast:false},
  cloud:{roughness:1,edge:.18,glow:.52,cast:false,fog:false}
}

function effect(type,shared) {
  const material=new THREE.ShaderMaterial({
    uniforms:shared,transparent:true,depthWrite:false,side:THREE.DoubleSide,
    blending:type==='shade'||type==='mist'?THREE.NormalBlending:THREE.AdditiveBlending,
    vertexShader:`
      uniform vec2 uBend;
      uniform float uCamZ;
      varying vec3 col;
      varying vec2 tex;
      varying float fade, fresnel;
      void main(){
        vec3 transformed=position;
        ${bendVertex}
        col=instanceColor;
        vec3 n=normalize(mat3(modelViewMatrix)*mat3(instanceMatrix)*normal);
        fresnel=1.-abs(dot(n,normalize(mvPosition.xyz)));
        tex=uv;
        fade=1.-smoothstep(220.,500.,-mvPosition.z);
      }`,
    fragmentShader:`
      varying vec2 tex;
      varying vec3 col;
      varying float fade, fresnel;
      void main(){
        vec2 p=abs(2.*tex-1.);
        float a=max(0.,1.-dot(p,p));
        ${({
          shade:'gl_FragColor=vec4(.045,.018,.061,col.r*a*a*fade);',
          glow:'gl_FragColor=vec4(col*1.75,a*a*a*a*fade);',
          mist:`
            vec2 st=tex*2.-1.;
            float d=length(st);
            float theta=atan(st.y,st.x);
            float cloud=d+.084*sin(5.*theta)+.054*cos(3.*theta);
            float density=max(max(col.r,col.g),col.b);
            float alpha=(1.-smoothstep(.39,.98,cloud))*density;
            vec3 paint=col/max(.001,density);
            gl_FragColor=vec4(paint*(1.21+.38*st.y)+.12*a*a,alpha);`,
          spark:'gl_FragColor=vec4(col*4.,pow(max(0.,1.-sqrt(p.x)-sqrt(p.y)),.82)*fade);',
          ribbon:'gl_FragColor=vec4(col*1.8, (1.-p.x*p.x)*tex.y*tex.y*fade);',
          bubble:'gl_FragColor=vec4(col,.023+.81*pow(fresnel,2.4));'
        })[type]}
      }`
  })
  material.forceSinglePass=true
  return material
}

// Each distinct geometry/finish is a single stream. The transform pool is
// reset each frame, so elbows, wrists and fingers can share a parent without
// allocating or walking thousands of THREE.Object3Ds every tick.
function batches(scene,shared) {
  const {geometry,texture}=createModels()
  const depth=new THREE.MeshDepthMaterial({depthPacking:THREE.RGBADepthPacking})
  depth.onBeforeCompile=shader=>bend(shader,shared)
  const streams=new Map(), finishes=new Map(), pool=[]
  const pos=new THREE.Vector3(),scale=new THREE.Vector3(),rotation=new THREE.Euler(0,0,0,'YXZ')
  const q=new THREE.Quaternion(),tint=new THREE.Color()
  let used=0
  function at(parent,x=0,y=0,z=0,rx=0,ry=0,rz=0,sx=1,sy=1,sz=1) {
    const i=used++, mat=pool[i]??(pool[i]=new THREE.Matrix4())
    mat.compose(pos.set(x,y,z),q.setFromEuler(rotation.set(rx,ry,rz)),scale.set(sx,sy,sz))
    return parent?mat.premultiply(parent):mat
  }
  function finish(name,paint,vertexColors) {
    const key=name+'|'+paint+'|'+vertexColors
    if(finishes.has(key)) return finishes.get(key)
    const style=styles[name]
    if(!style) {
      const fx=effect(name,shared)
      finishes.set(key,fx)
      return fx
    }
    const {roughness,metalness=0,fog=true}=style
    const mat=new THREE.MeshStandardMaterial({roughness,metalness,vertexColors,fog,...texture(paint)})
    // Clouds belong to the distant sky, outside the bending rail corridor.
    const uniforms=name==='cloud'?{...shared,uBend:uniform(new THREE.Vector2())}:shared
    mat.onBeforeCompile=shader=>lightPaint(shader,uniforms,style)
    mat.customProgramCacheKey=()=>style.windows?'coach':'standard'
    finishes.set(key,mat)
    return mat
  }
  function make(stream,size) {
    const {shape,style,paint,mesh:old}=stream
    const geo=geometry[shape]
    const mat=finish(style,paint,!!geo.attributes.color)
    const inst=new THREE.InstancedMesh(geo,mat,size)
    inst.name=shape+' / '+style+' / '+paint
    inst.frustumCulled=false // centerline culling is done before the bend
    inst.matrixAutoUpdate=false
    inst.instanceMatrix.setUsage(THREE.DynamicDrawUsage)
    inst.setColorAt(0,tint)
    inst.instanceColor.setUsage(THREE.DynamicDrawUsage)
    inst.castShadow=!!styles[style]&&styles[style].cast!==false
    inst.receiveShadow=!!styles[style]&&style!=='far'&&style!=='cloud'
    if(inst.castShadow) inst.customDepthMaterial=depth
    inst.renderOrder=style==='shade'?1:styles[style]?0:2
    inst.count=0
    if(old) {
      inst.instanceMatrix.array.set(old.instanceMatrix.array)
      inst.instanceColor.array.set(old.instanceColor.array)
      inst.count=old.count
      scene.remove(old)
      old.dispose()
    }
    scene.add(inst)
    return stream.mesh=inst
  }
  function draw(shape,matrix,c=0xffffff,style='matte',paint='',alpha=1) {
    const key=shape+'|'+style+'|'+paint
    let stream=streams.get(key)
    if(!stream) {
      stream={shape,style,paint}
      streams.set(key,stream)
      make(stream,shape==='box'||shape==='tie'?512:32)
    }
    let mesh=stream.mesh
    if(mesh.count===mesh.instanceMatrix.count) mesh=make(stream,mesh.count*2)
    mesh.setMatrixAt(mesh.count,matrix)
    tint.setHex(c).multiplyScalar(alpha)
    mesh.setColorAt(mesh.count++,tint)
  }
  const api={at,draw}
  return (game,c,palette)=>{
    used=0
    for(const {mesh} of streams.values()) mesh.count=0
    drawScene(api,game,c,palette)
    for(const {mesh} of streams.values()) {
      mesh.visible=mesh.count>0
      if(!mesh.visible) continue
      mesh.instanceMatrix.needsUpdate=true
      mesh.instanceColor.needsUpdate=true
    }
  }
}

// The same HDR sky is captured for roughness-dependent reflections and drawn
// at infinity. The thin bank of light at the horizon gives metal a bright rim.
function skyDome(gpu,scene) {
  const uniforms={zenith:uniform(color(0)),horizon:uniform(color(0)),sunDir:uniform(new THREE.Vector3()),capture:uniform(false)}
  const dome=new THREE.Mesh(new THREE.SphereGeometry(1,40,24),new THREE.ShaderMaterial({
    uniforms,side:THREE.BackSide,depthWrite:false,
    vertexShader:`
      varying vec3 ray;
      void main(){
        ray=position;
        gl_Position=(projectionMatrix * vec4(mat3(viewMatrix)*position,1.)).xyww;
      }`,
    fragmentShader:`
      varying vec3 ray;
      uniform vec3 zenith,horizon,sunDir;
      uniform bool capture;
      void main(){
        vec3 r=normalize(ray);
        float h=max(0.,r.y);
        vec3 sky=mix(horizon,zenith,pow(smoothstep(.006,.283,h),.39));
        float s=max(dot(r,sunDir),0.);
        sky+=vec3(1.,.68,.24)*(.15*pow(s,20.)+.48*pow(s,95.)+1.87*pow(s,650.));
        sky+=vec3(9.,7.,3.5)*smoothstep(.9985,.9989,s);
        if(capture) sky=mix(vec3(.32,.18,.16),sky,smoothstep(-.16,.012,r.y));
        gl_FragColor=vec4(sky,1.);
      }`
  }))
  dome.frustumCulled=false
  dome.renderOrder=-5
  scene.add(dome)
  const generator=new THREE.PMREMGenerator(gpu)
  const backdrop=new THREE.Scene()
  backdrop.add(dome.clone())
  let current,environment
  return (p,c)=>{
    if(p!==current) {
      uniforms.zenith.value.setHex(p.sky)
      uniforms.horizon.value.setHex(p.haze)
      uniforms.sunDir.value.set(-.57,.42,.72).normalize()
      environment?.dispose()
      uniforms.capture.value=true
      environment=generator.fromScene(backdrop,0,.1,50,{size:256})
      uniforms.capture.value=false
      scene.environment=environment.texture
      current=p
    }
    uniforms.sunDir.value.set(.425,.177,2*c.chase-1).normalize()
  }
}

const quadVertex=`
  varying vec2 vUv;
  void main(){vUv=uv;gl_Position=vec4(position.xy,0.,1.);}
`
// Filter scene-linear light before ACES. Downsample and extract highlights
// in the horizontal pass, then blur vertically. Five bilinear samples stand
// in for a nine-tap Gaussian. The final pass owns the one sRGB conversion.
function postProcessing(gpu,view) {
  const type=gpu.extensions.has('EXT_color_buffer_float')?THREE.HalfFloatType:THREE.UnsignedByteType
  const target=(main=false)=>new THREE.WebGLRenderTarget(1,1,{
    type,depthBuffer:main,samples:main?min(gpu.capabilities.maxSamples,4):0
  })
  const full=target(true), across=target(), bloom=target()
  full.depthTexture=new THREE.DepthTexture(1,1,THREE.UnsignedIntType)
  const screen=new THREE.Scene(), camera=new THREE.OrthographicCamera(-1,1,1,-1,0,1)
  const quad=new THREE.Mesh(new THREE.PlaneGeometry(2,2),null)
  quad.frustumCulled=false
  screen.add(quad)
  const filter=(uniforms,fragmentShader,toneMapped=false)=>new THREE.ShaderMaterial({
    uniforms,vertexShader:quadVertex,fragmentShader,depthTest:false,depthWrite:false,toneMapped
  })
  const blur=(source,extract)=>filter({source:uniform(source.texture),stepUV:uniform(new THREE.Vector2())},`
    uniform sampler2D source;
    uniform vec2 stepUV;
    varying vec2 vUv;
    vec3 sampleAt(float offset) {
      vec3 c=texture2D(source,vUv+stepUV*offset).rgb;
      ${extract?`float l=dot(c,vec3(.2126,.7152,.0722));
      c*=smoothstep(.85,1.65,l)*(1.-.85/max(.85,l));`:''}
      return min(c,vec3(6.));
    }
    void main(){
      vec3 b=sampleAt(0.)*.227027;
      b+=(sampleAt(1.384615)+sampleAt(-1.384615))*.316216;
      b+=(sampleAt(3.230769)+sampleAt(-3.230769))*.070270;
      gl_FragColor=vec4(b,1.);
    }`)
  const h=blur(full,true),v=blur(across,false)
  const final=filter({
    source:uniform(full.texture),halo:uniform(bloom.texture),speed:uniform(0),flash:uniform(0),
    zBuffer:uniform(full.depthTexture),nearFar:uniform(new THREE.Vector2(view.near,view.far)),
    texel:uniform(new THREE.Vector2())
  },`
    varying vec2 vUv;
    uniform sampler2D source,halo,zBuffer;
    uniform float speed,flash;
    uniform vec2 nearFar,texel;
    float depth(vec2 uv) {
      float d=texture2D(zBuffer,uv).x;
      return nearFar.x*nearFar.y/mix(nearFar.y,nearFar.x,d);
    }
    // Opposite depth differences cancel on a plane. Concave creases get
    // contact darkening, with a fine ink edge at silhouette discontinuities.
    vec2 contour(float z,vec2 offset) {
      vec2 dz=vec2(depth(vUv+offset),depth(vUv-offset))/z-1.;
      vec2 closer=max(-dz,vec2(0.))*(1.-smoothstep(vec2(.08),vec2(.26),-dz));
      float crease=max(0.,dot(closer-max(dz,vec2(0.)),vec2(1.)));
      return vec2(smoothstep(.021,.09,max(dz.x,dz.y)),smoothstep(.003,.046,crease));
    }
    void main(){
      vec3 c=texture2D(source,vUv).rgb;
      float z=depth(vUv);
      vec2 edge=contour(z,vec2(texel.x,0.))+contour(z,vec2(0.,texel.y));
      vec2 ao=contour(z,texel*2.75)+contour(z,vec2(-texel.x,texel.y)*2.75);
      float shade=dot(min(edge,vec2(1.)),vec2(.25,.14))+.135*ao.y;
      c*=1.-shade*(1.-smoothstep(87.,249.,z))*vec3(.91,.84,.59);
      c+=texture2D(halo,vUv).rgb*vec3(.39,.32,.24);
      c*=vec3(1.038,1.,.967);
      vec2 q=(vUv-.5)*2.;
      c*=1.-(.115+.14*speed)*smoothstep(.42,1.97,dot(q,q));
      gl_FragColor=vec4(c,1.);
      #include <tonemapping_fragment>
      float gray=dot(gl_FragColor.rgb,vec3(.2126,.7152,.0722));
      gl_FragColor.rgb=mix(vec3(gray),gl_FragColor.rgb,1.11);
      gl_FragColor.rgb=mix(gl_FragColor.rgb,vec3(1.),flash);
      #include <colorspace_fragment>
    }`,true)
  function pass(material,output) {
    quad.material=material
    gpu.setRenderTarget(output)
    gpu.render(screen,camera)
  }
  return (scene,view,c,w,height,flash)=>{
    if(full.width!==w||full.height!==height) {
      const sw=max(1,w>>1),sh=max(1,height>>1)
      full.setSize(w,height)
      across.setSize(sw,sh)
      bloom.setSize(sw,sh)
      const stroke=max(.96,height/840)
      final.uniforms.texel.value.set(stroke/w,stroke/height)
      const width=max(1.1,height/480)
      h.uniforms.stepUV.value.set(width/sw,0)
      v.uniforms.stepUV.value.set(0,width/sh)
    }
    final.uniforms.speed.value=c.speed
    final.uniforms.flash.value=clamp(flash)
    gpu.setRenderTarget(full)
    gpu.render(scene,view)
    pass(h,across)
    pass(v,bloom)
    pass(final,null)
  }
}

export function renderer(canvas) {
  const gpu=new THREE.WebGLRenderer({canvas,antialias:false,alpha:false,powerPreference:'high-performance'})
  let active=createScene(gpu)
  // Three restores its internal GL state first. Start fresh batches and
  // render targets so resize/dispose never touches a previous context's handles.
  canvas.addEventListener('webglcontextrestored',()=>{active=createScene(gpu)})
  return {resize:()=>active.resize(),draw:game=>active.draw(game)}
}

function createScene(gpu) {
  const canvas=gpu.domElement
  gpu.outputColorSpace=THREE.SRGBColorSpace
  gpu.toneMapping=THREE.ACESFilmicToneMapping
  gpu.toneMappingExposure=1.015
  gpu.shadowMap.enabled=true
  // Three r188 merged PCFSoftShadowMap into radius-filtered PCFShadowMap.
  gpu.shadowMap.type=THREE.PCFShadowMap
  const scene=new THREE.Scene(), view=new THREE.PerspectiveCamera(50,1,.48,1800)
  scene.fog=new THREE.Fog(0xffefd3,43,485)
  const sun=new THREE.DirectionalLight(0xffebca,2.44)
  const fill=new THREE.HemisphereLight(0xccedff,0xffbd9f,1.18)
  sun.castShadow=true
  sun.shadow.mapSize.set(2048,2048)
  sun.shadow.normalBias=.044
  sun.shadow.bias=-.00021
  sun.shadow.radius=2.1
  scene.add(sun,sun.target,fill)
  scene.environmentIntensity=.49
  const shared={
    uBend:uniform(new THREE.Vector2()),uCamZ:uniform(0),
    uRimColor:uniform(color(0xffefd2)),uRimStrength:uniform(1),
    uShadowTint:uniform(color(0x526998))
  }
  const populate=batches(scene,shared), sky=skyDome(gpu,scene), post=postProcessing(gpu,view)
  let w=0,h=0
  function resize() {
    const ratio=min(window.devicePixelRatio||1,2)
    const width=max(1,canvas.clientWidth),height=max(1,canvas.clientHeight)
    if(w===width&&h===height&&ratio===gpu.getPixelRatio()) return false
    w=width
    h=height
    gpu.setPixelRatio(ratio)
    gpu.setSize(w,h,false)
    return true
  }
  function draw(game) {
    if(gpu.getContext().isContextLost()) return
    const c=frameView(view,game,w/h),p=palettes[game.state[36]]||palettes[0]
    const s=game.scene
    shared.uCamZ.value=c.eye[2]
    shared.uBend.value.set(-s[3]*c.chase,s[4]*c.chase)
    shared.uRimColor.value.setHex(p.sun)
    shared.uRimStrength.value=1.02+.46*c.home
    shared.uShadowTint.value.setHex(p.shadow)
    scene.fog.color.setHex(p.haze)
    scene.fog.near=mix(60,117,c.chase)
    scene.fog.far=mix(354,546,c.chase)
    fill.color.setHex(p.fill)
    sun.color.setHex(p.sun)
    sun.intensity=p.intensity
    const extent=mix(58,125,c.chase)
    const light=sun.shadow.camera
    if(extent!==light.right) {
      Object.assign(light,{left:-extent,right:extent,top:extent,bottom:-extent,near:1,far:560})
      light.updateProjectionMatrix()
    }
    sun.target.position.set(c.x*.56,c.ground+9,c.z+mix(-12,59,c.chase))
    sun.position.set(mix(-128,148,c.chase),183,mix(127,-71,c.chase)).add(sun.target.position)
    sky(p,c)
    populate(game,c,p)
    post(scene,view,c,canvas.width,canvas.height,c.menu?0:s[6])
  }
  return {resize,draw}
}
