const canvas = document.querySelector('#scene')
const ui = document.querySelector('#ui')
const notice = document.querySelector('#notice')
const profileKey = 'rail-rush.profile.v1'
const triangleCapacity = 4096, cueCapacity = 64
const fmt = n => n.toLocaleString('en-US')
let toastTimer
function toast(message) {
  notice.textContent = message
  notice.hidden = false
  clearTimeout(toastTimer)
  toastTimer = setTimeout(() => { notice.hidden = true }, 2300)
}

async function loadEngine() {
  let failure
  for (const path of ['./subway_wasm.wasm', '../build/web/subway_wasm.wasm']) {
    try {
      const response = await fetch(path)
      if (!response.ok) throw Error(path + ' returned ' + response.status)
      const {instance} = await WebAssembly.instantiate(await response.arrayBuffer(), {})
      const e = instance.exports
      if (!e.subway_save_state || !e.subway_ui_action) throw Error('Outdated Rail Rush build')
      e.__wasm_call_ctors?.()
      return e
    } catch (err) { failure = err }
  }
  throw failure
}

// HudState and AudioCue contain only 32-bit fields. Indexes count words, not bytes.
class Engine {
  constructor(e) {
    this.e = e
    this.h = e.subway_create()
    const alloc = size => e.blood_alloc(size, 16) >>> 0
    this.tris = alloc(40 * triangleCapacity)
    this.audio = alloc(16 * cueCapacity)
    this.hud = alloc(252)
    this.save = alloc(104)
    this.views()
    try {
      const raw = localStorage.getItem(profileKey)
      if (!raw) return
      const bytes = Uint8Array.from(atob(raw), c => c.charCodeAt(0))
      if (bytes.length !== 104) throw Error('Wrong profile size')
      this.profile.set(bytes)
      const p = new Uint32Array(this.buffer, this.save, 26)
      if (p[7]>7 || p[8]>7 || p[11]>5 || p[12]>3 || p.slice(13,17).some(n=>n>6)
        || p[17]<1 || p[17]>30 || !e.subway_load_state(this.h, this.save)) throw Error('Invalid profile')
    } catch { toast('Could not load your local save') }
  }
  views() {
    const buffer = this.e.memory.buffer
    if (this.buffer === buffer) return
    this.buffer = buffer
    this.u = new Uint32Array(buffer, this.hud, 63)
    this.f = new Float32Array(buffer, this.hud, 63)
    this.mesh = new Uint8Array(buffer, this.tris, 40 * triangleCapacity)
    this.cues = new Uint32Array(buffer, this.audio, 4 * cueCapacity)
    this.mix = new Float32Array(buffer, this.audio, 4 * cueCapacity)
    this.profile = new Uint8Array(buffer, this.save, 104)
  }
  persist() {
    if (!this.e.subway_save_state(this.h, this.save)) return
    this.views()
    try { localStorage.setItem(profileKey, btoa(String.fromCharCode(...this.profile))) }
    catch { if (!this.warned) toast('Local saving is unavailable'); this.warned = true }
  }
  read() {
    this.e.subway_hud(this.h, this.hud)
    this.views()
  }
  tick(dt) {
    const {e,h} = this
    e.subway_step(h, dt)
    this.count = e.subway_copy_tris(h, this.tris, triangleCapacity) >>> 0
    this.cueCount = e.subway_copy_audio(h, this.audio, cueCapacity) >>> 0
    this.read()
  }
}

// One instance per ABI triangle. There is no per-vertex JavaScript conversion.
function renderer(gl) {
  const program = gl.createProgram()
  function shader(kind, source) {
    const sh = gl.createShader(kind)
    gl.shaderSource(sh, source)
    gl.compileShader(sh)
    if (!gl.getShaderParameter(sh, gl.COMPILE_STATUS)) throw Error(gl.getShaderInfoLog(sh))
    gl.attachShader(program, sh)
    gl.deleteShader(sh)
  }
  shader(gl.VERTEX_SHADER, `#version 300 es
    precision highp float;
    precision highp int;
    layout(location=0) in vec2 a;
    layout(location=1) in vec2 b;
    layout(location=2) in vec2 c;
    layout(location=3) in uvec3 argb;
    uniform vec2 viewport;
    out vec4 tint;
    void main() {
      vec2 p = gl_VertexID==0 ? a : (gl_VertexID==1 ? b : c);
      gl_Position = vec4(p / viewport * vec2(2.,-2.) + vec2(-1.,1.),0.,1.);
      uint v = argb[gl_VertexID];
      tint = vec4((v>>16u)&255u,(v>>8u)&255u,v&255u,v>>24u) / 255.;
    }`)
  shader(gl.FRAGMENT_SHADER, `#version 300 es
    precision highp float;
    in vec4 tint;
    out vec4 pixel;
    void main() { pixel = tint; }`)
  gl.linkProgram(program)
  if (!gl.getProgramParameter(program, gl.LINK_STATUS)) throw Error(gl.getProgramInfoLog(program))
  gl.useProgram(program)
  const view = gl.getUniformLocation(program, 'viewport')
  gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer())
  gl.bufferData(gl.ARRAY_BUFFER, 40 * triangleCapacity, gl.DYNAMIC_DRAW)
  for (let i=0; i<4; i++) {
    gl.enableVertexAttribArray(i)
    if (i<3) gl.vertexAttribPointer(i,2,gl.FLOAT,false,40,i*8)
    else gl.vertexAttribIPointer(i,3,gl.UNSIGNED_INT,40,24)
    gl.vertexAttribDivisor(i,1)
  }
  gl.enable(gl.BLEND)
  gl.blendFunc(gl.SRC_ALPHA,gl.ONE_MINUS_SRC_ALPHA)
  return game => {
    gl.viewport(0,0,canvas.width,canvas.height)
    gl.uniform2f(view, canvas.width, canvas.height)
    if (!game.count) return
    gl.bufferSubData(gl.ARRAY_BUFFER, 0, game.mesh, 0, 40 * game.count)
    gl.drawArraysInstanced(gl.TRIANGLES,0,3,game.count)
  }
}

const symbols = {
  coin:'<circle cx="16" cy="16" r="14" fill="#eb8117"/><circle cx="16" cy="14" r="12" fill="#ffe641" stroke="#fff799" stroke-width="2"/><circle cx="16" cy="14" r="8.5" stroke="#f3a019" stroke-width="2"/><path fill="#fffca1" d="m17 6-6 10h4l-1 6 7-10h-4z"/>',
  key:'<g transform="rotate(42 16 16)" fill="#4ef3ff" stroke="#d6ffff" stroke-width="2"><path d="M13 15h6v8h4v5H13z"/><circle cx="16" cy="10" r="8"/><circle cx="16" cy="10" r="3" fill="#203968"/></g>',
  trophy:'<path stroke="#ffcf4a" stroke-width="3" d="M10 8H3q0 10 10 10m9-10h7q0 10-10 10M16 20v6M9 28h14"/><path fill="#ffca2a" stroke="#fff5a3" stroke-width="2" d="M8 4h16q0 17-8 17T8 4Z"/><path fill="#ed8417" d="m16 7 1.4 3 3.5.6-2.5 2.3.5 3.4-2.9-1.6-3 1.6.5-3.4-2.5-2.3 3.6-.6z"/>',
  missions:'<rect x="5" y="5" width="22" height="25" rx="4" fill="#e1f5ff" stroke="#5493ef" stroke-width="2"/><rect x="10" y="2" width="12" height="6" rx="2" fill="#ffc427"/><path d="m10 17 4 4 8-9" stroke="#04af83" stroke-width="4"/>',
  shop:'<path d="M6 12h20v16H6z" fill="#ffd26b"/><path d="M5 4h22l3 9q-2 6-7 2-4 4-7 0-4 4-7 0-4 4-7-2z" fill="#ff5169"/><path fill="#fff3cc" d="M10 4h4v9q-3 5-6 0zm9 0h4l2 9q-3 5-6 0z"/><path d="M13 28v-9h8v9" fill="#235599"/>',
  runners:'<path fill="currentColor" d="M4 15V3l8 5h8l8-5v12l2 2v8l-6 5H8l-6-5V17z"/><rect x="5" y="12" width="22" height="14" rx="6" fill="#112447" stroke="white" stroke-width="2"/><path d="M12 18v3m8-3v3" stroke="#60fffc" stroke-width="3"/>',
  boards:'<g transform="rotate(-37 16 16)"><rect x="1" y="9" width="30" height="14" rx="7" fill="currentColor" stroke="#e7fcff" stroke-width="2"/><path d="M8 11v10m16-10v10" stroke="#184b7a" stroke-width="3"/><path d="m18 10-7 7h5l-2 5 7-7h-5z" fill="#fff176"/></g>',
  cities:'<circle cx="16" cy="16" r="14" fill="#309df3" stroke="#9aefff" stroke-width="2"/><path fill="#60efab" d="m5 9 6-5 8 1-1 5-6 1v4l-4-1zm17 3 7 2-1 8-5 3-2-5-3-3zm-16 5 9 2 2 4-4 6-5-4z"/>',
  settings:'<path d="M13 2h6l1 4 3 1 4-1 3 5-3 4v2l3 4-3 5-4-1-3 2-1 3h-6l-1-3-3-2-4 1-3-5 3-4v-2l-3-4 3-5 4 1 3-1Z" fill="#a7c8ff"/><circle cx="16" cy="16" r="6" fill="#183458" stroke="white" stroke-width="2"/>',
  play:'<path fill="currentColor" d="M5 4 18 16 5 28V20L10 16 5 12zm11 0 13 12-13 12v-8l5-4-5-4z"/>',
  pause:'<path stroke="white" stroke-width="6" d="M10 7v18M22 7v18"/>',
  close:'<path stroke="white" stroke-width="4" d="m8 8 16 16M8 24 24 8"/>'
}
const icon = (name,color='') => `<svg aria-hidden="true" style="color:${color}" viewBox="0 0 32 32" fill="none" stroke-linejoin="round" stroke-linecap="round">${symbols[name]}</svg>`
const chip = (name,n) => `<span class="chip" aria-label="${name} ${n}">${icon(name,'#2be7ef')}${name==='trophy'?'<small>BEST</small>':''}${fmt(n)}</span>`
const button = (op,arg,label,style='',disabled=false) => `<button class="${style}" data-op="${op}" data-arg="${arg}" ${disabled?'disabled':''}>${label}</button>`
const action = (id,label,style='') => button(0,id,label,style)
function home(u) {
  const navigation = [['Missions',10],['Shop',7],['Runners',8],['Boards',9],['Cities',11],['Settings',12]]
  return `<div class="top">${chip('trophy',u[4])}<div class="stats">${chip('coin',u[6])}${chip('key',u[7])}${chip('boards',u[8])}</div></div>
    ${document.querySelector('#logo').innerHTML}
    ${button(1,0,icon('play')+' TAP OR PRESS SPACE TO PLAY','primary play')}
    <nav aria-label="Rail yard">${navigation.map(([label,id])=>button(4,id,icon(label.toLowerCase(),id===8?'#ff8939':'#2be7ef')+(id===11?'<span>Cities<span class="wide"> &amp; modes</span></span>':label))).join('')}</nav>`
}

const runners = ['Dash','Nova','Volt','Jade','Blaze','Echo','Pixel','Apex']
const boards = ['Classic Railer','Sky Hopper','Low Rider','Nitro Bolt','Turbo Glide','Twin Wing','Aero Float','Blink Rail']
const abilities = ['Crash shield','Super jump','Stay low','Super speed','Speed boost','Double jump','Smooth drift','Zap sideways']
const colors = ['#ff6826','#1be3df','#ff4782','#a16bff','#b0f226','#ffc734','#3179ff','#fcf8ff']
const cities = ['Frostlight Yard','Starfall Junction','Ember Foundry','Overgrowth Line','Cobalt Terminus','Duskbell Crossing']
const cityColors = ['#363593,#4acffa','#864efb,#ed4ceb','#c04c23,#ffaf48','#156465,#81b9c0','#002e7f,#478cf0','#998bdb,#ffb9ab']
const modes = ['Classic','Time Attack','Floor Is Lava','Mystery Hurdles']
const modeTips = ['Run as far as you can','Collect time bonuses to stay in the race','Keep clear of the molten track','Watch for gates that change shape']
const powers = ['Jetpack','Sneakers','Magnet','2× Multiplier','Hoverboard','Shield','Pogo']
const goods = ['Hoverboard','Headstart','Score Booster','Mystery Box']
const row = (title,info,control,art='',selected=false) => `<div class="row ${selected?'selected':''}">${art}<div class="info">${title}${info?`<small>${info}</small>`:''}</div>${control}</div>`
const price = cost => icon('coin')+' '+fmt(cost)
const meter = value => `<div class="bar"><i style="width:${Math.min(100,Math.max(0,value*100))}%"></i></div>`
const back = button(3,0,'Home')
const openBoxes = u => u[11] ? button(14,0,`Open mystery box · ${u[11]} left`):''
function modal(title,html,u,canClose=true) {
  return `<div class="veil"><section role="dialog" aria-labelledby="title" aria-modal="true">
    <header><h1 id="title">${title}</h1>${u?chip('coin',u[6]):''}${canClose?'<button class="close" aria-label="Home" data-op="3">'+icon('close')+'</button>':''}</header>
    <div class="scroll">${html}</div></section></div>`
}
function equipment(u,isBoard) {
  const items = isBoard ? boards : runners
  const costs = isBoard ? [0,2000,4000,6000,8000,12000,15000,20000] : [0,1500,3000,5000,8000,12000,18000,25000]
  return modal(isBoard?'Boards':'Runners',items.map((name,i)=>{
    const owned = u[isBoard?40:39] & 1<<i
    const selected = u[isBoard?38:37] === i
    const label = selected?'Equipped':owned?'Select':'Buy '+price(costs[i])
    const art = icon(isBoard?'boards':'runners',colors[(i+Number(isBoard))%8])
    return row(name,isBoard?abilities[i]:'',button(isBoard?10:9,i,label,'primary compact',selected),art,selected)
  }).join(''),u)
}
function shop(u) {
  const costs = [300,2000,3000,500]
  const upgrades = [500,1500,3000,6000,12000,25000]
  const items = goods.map((name,i)=>row(name,i===3?'Opens immediately':'Owned · '+fmt(u[i+8]),
    button(7,i,price(costs[i]),'primary compact'))).join('')
  const levels = powers.slice(0,4).map((name,i)=>{
    const level = u[54+i]
    const duration = (i?[10,11.5,13.4,15.8,19,24,30]:[8,9,10.5,12.5,15,19,25])[level]
    const pips = Array.from({length:7},(_,k)=>`<i class="${k<=level?'on':''}"></i>`).join('')
    return row(name,`${duration}s <span class="pips">${pips}</span>`,button(8,i,level>=6?'Max':price(upgrades[level]),'compact primary',level>=6))
  }).join('')
  return modal('Shop',`<h2>Supplies</h2>${items}${openBoxes(u)}<h2>Power upgrades</h2>${levels}`,u)
}
function missions(u,skip) {
  // The C HUD supplies goals and progress. Keep these labels in sync with meta.blood.
  const labels = ['Collect coins','Jump','Roll','Dodge barriers','Ride hoverboards','Score in one run','Grab power-ups','Land on train roofs','Stumble into bushes']
  const index = u[43]-1, round = Math.floor(index/9)
  const offsets = [0,2+round,6+round%3]
  const words = ['RAIL','SPARK','DEPOT','SIGNAL','RUSH','CARGO','TUNNEL','BOLT','TRACK','SWITCH']
  const list = [0,1,2].map(i=>{
    const current = u[45+i*2], goal = u[46+i*2]
    const done = u[44] & 1<<i
    return row(labels[(index+offsets[i])%9],`${fmt(current)} / ${fmt(goal)}${meter(current/Math.max(1,goal))}`,
      done?'Done':skip?button(13,i,'Skip '+price(500+100*u[43]),'compact'):'')
  }).join('')
  const letters = Array.from(words[u[53]%10].slice(0,u[52]),(letter,i)=>`<b class="${u[51]&1<<i?'on':''}">${letter}</b>`).join('')
  return `<h2>Set ${u[43]} · ${u[13]}× multiplier</h2>${list}${skip?`<h2>Daily word hunt · Streak ${u[53]}</h2><div class="tiles">${letters}</div>`:''}`
}
function routes(u) {
  const select = (op,i,active) => button(op,i,active?'Selected':'Select','compact',active)
  const places = cities.map((name,i)=>row(name,'',select(11,i,i===u[2]),
    `<i class="swatch" style="background:linear-gradient(135deg,${cityColors[i]})"></i>`,i===u[2])).join('')
  const rules = modes.map((name,i)=>row(name,modeTips[i],select(12,i,i===u[1]),'',i===u[1])).join('')
  return modal('Cities & modes',`<h2>Mode</h2>${rules}<h2>City</h2>${places}`)
}
function settings(u) {
  const switches = ['Sound effects','Music'].map((name,i)=>row(name,'',button(15+i,0,u[59+i]?'On':'Off',u[59+i]?'primary compact':'compact'))).join('')
  const controls = [['Switch lanes','← → or A D'],['Jump / roll','↑ ↓ or W S'],['Hoverboard','Double-tap or Space'],['Headstart / score booster','1 / 2'],['Pause or resume','P or Esc'],['Restart','R']]
  return modal('Settings',switches+'<h2>Swipe or use the keyboard</h2>'+controls.map(([name,key])=>row(name,'',`<span class="caption">${key}</span>`)).join(''))
}
function results(u) {
  return modal('Run complete',`<div class="center">${u[58]?'<h2>New high score!</h2>':'<h2>Final score</h2>'}
    <div class="big">${fmt(u[3])}</div><div class="stats">${chip('coin',u[5])}${chip('trophy',u[4])}</div>
    <p class="caption">${fmt(u[15])} m · ${u[12]}× multiplier</p>
    <div class="buttons">${openBoxes(u)}</div><div class="buttons">${back}${button(4,7,'Shop')}${button(17,0,'Play again','primary')}</div></div>`,null,false)
}
function running() {
  return `<div class="danger" hidden></div><div class="top">
    <button class="pause" aria-label="Pause" data-op="0" data-arg="6">${icon('pause')}</button>
    <span class="chip" id="clock"></span>
    <div class="stats"><span class="chip"><span class="mult" id="multi"></span><span id="score"></span></span>
    <span class="chip">${icon('coin')}<span id="coins"></span></span></div></div>
    <div id="powers">${powers.map(label=>`<div class="meter">${label}${meter(1)}</div>`).join('')}</div>
    <div class="boosts">${action(7,'','primary')}${action(8,'','primary')}</div>`
}
function overlay(u) {
  switch (u[0]) {
    case 0: return home(u)
    case 1: case 2: return running()
    case 3: return modal('Paused',missions(u,false)+`<div class="buttons">${back}${button(2,0,'Resume','primary')}</div>`,null,false)
    case 4: return '<div class="count"></div>'
    case 5: return modal('Save me',`<div class="center">${chip('key',u[7])}<div class="ring"></div><div class="buttons">
      ${button(6,0,'Skip')}${button(5,0,'Save me · '+icon('key')+' '+u[21],'primary',u[7]<u[21])}</div></div>`,null,false)
    case 6: return results(u)
    case 7: return shop(u)
    case 8: case 9: return equipment(u,u[0]===9)
    case 10: return modal('Missions',missions(u,true),u)
    case 11: return routes(u)
    case 12: return settings(u)
  }
}
let screen = -1, run
function show(game,force=false) {
  const {u,f} = game
  if (screen!==u[0] || force) {
    const offset = screen===u[0] ? ui.querySelector('.scroll')?.scrollTop : 0
    if (screen!==-1) game.persist()
    screen = u[0]
    ui.innerHTML = overlay(u)
    if (offset) ui.querySelector('.scroll').scrollTop = offset
    if (screen===1 || screen===2) {
      run = {
        score:ui.querySelector('#score'), coins:ui.querySelector('#coins'), multi:ui.querySelector('#multi'),
        clock:ui.querySelector('#clock'), danger:ui.querySelector('.danger'),
        meters:[...ui.querySelectorAll('.meter')], offers:[...ui.querySelectorAll('.boosts button')]
      }
    }
  }
  if (screen===1 || screen===2) {
    run.score.textContent = fmt(u[3])
    run.coins.textContent = fmt(u[5])
    run.multi.textContent = '×'+u[12]
    run.clock.hidden = u[1]!==1
    if (!run.clock.hidden) run.clock.textContent = Math.ceil(f[23])+'s'
    run.danger.hidden = f[36]<=0
    const indexes = [24,26,28,30,32,34,35]
    run.meters.forEach((el,i)=>{
      const left = f[indexes[i]]
      el.hidden = left<=0
      if (left>0) {
        const max = i<4 ? f[indexes[i]+1] : i===6 ? 2.8 : 30
        el.querySelector('i').style.width = Math.min(100,100*left/Math.max(0.1,max))+'%'
      }
    })
    run.offers.forEach((el,i)=>{
      el.hidden = screen!==2 || f[22]<=0 || u[41+i]>=3 || !u[9+i]
      if (!el.hidden) el.textContent = `${i+1} · ${goods[i+1]} ×${u[9+i]}`
    })
  } else if (screen===4) {
    ui.querySelector('.count').textContent = Math.max(1,Math.ceil(f[19]))
  } else if (screen===5) {
    const ring = ui.querySelector('.ring')
    ring.textContent = Math.max(0,Math.ceil(f[20]))
    ring.style.setProperty('--progress',Math.min(100,20*f[20])+'%')
  }
}

// Original Web Audio patches. Schedule short envelopes on the audio clock so
// successive pickups stay distinct even when several cues arrive in one tick.
class Synth {
  unlock() {
    if (!window.AudioContext) return
    if (!this.ctx) {
      const c = this.ctx = new AudioContext()
      this.noise = c.createBuffer(1,c.sampleRate,c.sampleRate)
      const samples = this.noise.getChannelData(0)
      for (let i=0;i<samples.length;i++) samples[i] = Math.random()*2-1
      this.master = c.createDynamicsCompressor()
      this.master.connect(c.destination)
      this.music = c.createGain()
      this.filter = c.createBiquadFilter()
      this.filter.type = 'lowpass'
      this.music.connect(this.filter).connect(this.master)
      this.step = 0
      this.next = c.currentTime
    }
    if (this.ctx.state==='suspended') this.ctx.resume().catch(()=>{})
  }
  sound(bus,at,type,from,to,duration,amount) {
    const c = this.ctx, amp = c.createGain()
    const noise = type==='noise'
    const source = noise?c.createBufferSource():c.createOscillator()
    const voice = noise?c.createBiquadFilter():source
    if (noise) {
      source.buffer = this.noise
      voice.type='bandpass'
      voice.Q.value=0.82
      source.connect(voice)
    } else source.type = type
    voice.frequency.setValueAtTime(from,at)
    voice.frequency.exponentialRampToValueAtTime(to,at+duration)
    amp.gain.setValueAtTime(0,at)
    amp.gain.linearRampToValueAtTime(amount,at+Math.min(0.009,duration*0.1))
    amp.gain.exponentialRampToValueAtTime(0.0001,at+duration)
    voice.connect(amp).connect(bus)
    source.start(at)
    source.stop(at+duration+0.01)
  }
  cue(id,pitch,volume,pan) {
    const c = this.ctx
    if (!c) return
    const bus = c.createStereoPanner()
    bus.pan.value = Math.max(-1,Math.min(1,pan))
    bus.connect(this.master)
    const t=c.currentTime
    const tone=(from,to,duration,type='sine',level=1,delay=0)=>this.sound(bus,t+delay,type,from,to,duration,volume*0.26*level)
    const hiss=(from,to,duration,level=1)=>tone(from,to,duration,'noise',level)
    const notes=(root,steps,interval=0.066)=>steps.forEach((n,i)=>{
      const f=root*2**(n/12)
      tone(f,f,0.29,'triangle',0.68,i*interval)
      tone(f*2,f*2,0.16,'sine',0.24,i*interval)
    })
    switch(id) {
      case 1: hiss(4800,440,0.16); break
      case 2: tone(240,670,0.23,'triangle'); break
      case 3: tone(190,1260,0.42,'triangle'); hiss(820,4700,0.35,0.48); break
      case 4: tone(130,52,0.11); hiss(500,90,0.12); break
      case 5: hiss(1300,180,0.4); tone(145,63,0.3,'triangle'); break
      case 6: {
        const n=pitch%15
        notes(659.25,[[0,2,4,7,9][n%5]+12*Math.floor(n/5)])
        break
      }
      case 7: notes(523,[0,4,7,14,16]); break
      case 8: notes(415,[7,4,0,-5]); break
      case 9: tone(95,590,0.4,'sawtooth',0.48); hiss(200,5200,0.26); break
      case 10: hiss(5500,150,0.65,1.6); tone(450,45,0.4,'square',0.44); break
      case 11: tone(170,46,0.27,'triangle',1.4); hiss(700,100,0.19); break
      case 12: hiss(2100,80,0.81,2); tone(220,28,0.66,'sawtooth',0.65); break
      case 13: notes(392,[0,5,9,12,17],0.094); break
      case 14: hiss(280,6500,0.83); tone(80,860,0.75,'triangle'); break
      case 15: notes(494,[0,7,12]); break
      case 16: hiss(3700,80,0.94,1.65); tone(192,70,0.58,'sawtooth',0.24); break
      case 17: notes(349,[0,4,7,12,16,19],0.088); break
      case 18: tone(290,770,0.21); notes(523,[7,2,12,16]); break
      case 19: notes(440,[0,7,9,4,12,16,19,24],0.11); break
      case 20: tone(720,550,0.076,'triangle',0.6); break
      case 21: notes(587,[0,7,14]); break
    }
  }
  update(game) {
    const c=this.ctx
    if (!c) return
    const {u,cues,mix, cueCount}=game
    if (u[59]) for (let i=0;i<cueCount*4;i+=4) this.cue(cues[i],cues[i+1],mix[i+2],mix[i+3])
    const playing=u[0]===1 || u[0]===2
    if (this.playing!==playing || this.enabled!==u[60]) {
      this.playing=playing
      this.enabled=u[60]
      this.filter.frequency.setTargetAtTime(playing?12000:650,c.currentTime,0.14)
      this.music.gain.setTargetAtTime(u[60]?(playing?0.41:0.19):0,c.currentTime,0.055)
    }
    if (!this.enabled || c.state!=='running') return
    this.next=Math.max(this.next,c.currentTime)
    while (this.next<c.currentTime+0.11) {
      const tick=this.step++%64, beat=tick%16
      const bass=[73.42,98,65.41,87.31][tick>>4]
      const play=(type,a,b,d,g)=>this.sound(this.music,this.next,type,a,b,d,g)
      if (beat%4===0 || beat===11) play('sine',152,42,0.23,0.62)
      if (beat%8===4) play('noise',1900,970,0.145,0.41)
      if (beat%2 || beat===14) play('noise',9400,5900,0.072,beat%4===3?0.17:0.09)
      if ([0,3,6,8,10,14].includes(beat)) {
        const f=bass*(beat===6?1.5:beat===14?2:1)
        play('triangle',f,f,0.21,0.38)
      }
      if (beat===2 || beat===7 || beat===13) {
        const f=bass*(beat===7?6:4)
        play('triangle',f,f,0.2,0.15)
        play('sine',f*1.5,f*1.5,0.28,0.08)
      }
      this.next+=60/132/4
    }
  }
}

function controls(game,synth) {
  const send = (op,arg=0) => {
    const {e,h,u}=game
    const before=u[6], queued=u[11]
    if (op) e.subway_ui_action(h,op,arg)
    else e.subway_input(h,arg)
    game.read()
    if (!op && (arg===5 || arg===7 || arg===8)) game.persist()
    if ((op===14 && game.u[11]<queued) || (op===7 && arg===3 && before>=500)) {
      const kind=['reward','coins','keys','hoverboards','headstarts','score boosters'][game.u[61]]
      toast('+'+fmt(game.u[62])+' '+(kind || 'reward'))
    } else if ((op===13 || op>=7 && op<=10) && game.u[6]===before && (op===13 || op<9 || !(game.u[op+30] & 1<<arg))) {
      toast('More coins needed')
    }
    show(game,!!op)
  }
  const input = id => send(0,id)
  window.addEventListener('pointerdown',()=>synth.unlock(),{passive:true})
  ui.addEventListener('click',ev=>{
    const hit=ev.target.closest('button[data-op]')
    if (hit) send(+hit.dataset.op,Number(hit.dataset.arg)||0)
  })
  const bindings={ArrowLeft:1,KeyA:1,ArrowRight:2,KeyD:2,ArrowUp:3,KeyW:3,ArrowDown:4,KeyS:4,Space:5,Digit1:7,Digit2:8}
  window.addEventListener('keydown',ev=>{
    if (ev.altKey || ev.metaKey || ev.ctrlKey || ev.repeat) return
    const code=ev.code
    if (!(code in bindings) && !['KeyP','Escape','KeyR','Enter'].includes(code)) return
    synth.unlock()
    if ((code==='Enter' || code==='Space') && ev.target.closest?.('button') && screen>=3) return
    ev.preventDefault()
    if (code==='Escape' || code==='KeyP') {
      if (screen===3) send(2)
      else if (screen===2 || screen===4) input(6)
      else if (screen>=7) send(3)
    } else if (code==='KeyR' && screen>=1 && screen<=6) send(17)
    else if (screen===0 && (code==='Space' || code==='Enter')) send(1)
    else if (screen===6 && (code==='Space' || code==='Enter')) send(17)
    else if ((screen===1 || screen===2) && bindings[code]) input(bindings[code])
  })
  let drag, tap = -Infinity
  canvas.addEventListener('pointerdown',ev=>{
    if (!ev.isPrimary || ev.button!==0) return
    canvas.setPointerCapture(ev.pointerId)
    drag={x:ev.clientX,y:ev.clientY,id:ev.pointerId,t:ev.timeStamp,screen}
  })
  function swipe(ev) {
    if (!drag || drag.id!==ev.pointerId || drag.screen!==screen) return
    const dx=ev.clientX-drag.x,dy=ev.clientY-drag.y
    if (Math.max(Math.abs(dx),Math.abs(dy))<Math.min(27,innerWidth*0.055)) return
    if (screen===1 || screen===2) input(Math.abs(dx)>Math.abs(dy)?(dx<0?1:2):(dy<0?3:4))
    drag=null
    tap=-Infinity
  }
  canvas.addEventListener('pointermove',swipe)
  canvas.addEventListener('pointercancel',()=>{drag=null})
  canvas.addEventListener('pointerup',ev=>{
    swipe(ev)
    if (!drag || ev.pointerId!==drag.id) return
    if (screen===drag.screen && screen===0) send(1)
    else if (screen===drag.screen && (screen===1 || screen===2) && ev.timeStamp-drag.t<300) {
      if (ev.timeStamp-tap<300) { input(5); tap=-Infinity }
      else tap=ev.timeStamp
    }
    drag=null
  })
  document.addEventListener('visibilitychange',()=>{
    if (document.hidden) {
      if (screen===2 || screen===4) input(6)
      game.persist()
      synth.ctx?.suspend()
    } else synth.ctx?.resume().catch(()=>{})
  })
  window.addEventListener('pagehide',()=>game.persist())
}

async function start() {
  const game=new Engine(await loadEngine())
  const gl=canvas.getContext('webgl2',{antialias:true,alpha:false,depth:false,stencil:false})
  if (!gl) throw Error('WebGL2 is required to play Rail Rush.')
  let draw=renderer(gl)
  const synth=new Synth()
  controls(game,synth)
  canvas.addEventListener('webglcontextlost',ev=>ev.preventDefault())
  canvas.addEventListener('webglcontextrestored',()=>{draw=renderer(gl)})
  let last=performance.now()
  const frame=now=>{
    const ratio=window.devicePixelRatio || 1
    const w=Math.max(1,Math.round(canvas.clientWidth*ratio)), h=Math.max(1,Math.round(canvas.clientHeight*ratio))
    if (canvas.width!==w || canvas.height!==h || screen===-1) {
      canvas.width=w
      canvas.height=h
      game.e.subway_set_viewport(game.h,w,h)
    }
    const dt=Math.max(0,Math.min(0.1,(now-last)/1000))
    last=now
    game.tick(dt)
    show(game)
    synth.update(game)
    if (!gl.isContextLost()) draw(game)
    requestAnimationFrame(frame)
  }
  requestAnimationFrame(frame)
}
start().catch(error=>{
  console.error(error)
  ui.innerHTML='<div class="veil"><section><div class="scroll center"><h1>Rail Rush</h1><p></p><div class="buttons"><button class="primary">Retry</button></div></div></section></div>'
  ui.querySelector('p').textContent=error.message.includes('WebGL2')?error.message:'Could not load the game. Check that the WASM build is available over HTTP.'
  ui.querySelector('button').onclick=()=>location.reload()
})
