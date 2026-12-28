const canvas = document.querySelector('#scene')
const ui = document.querySelector('#ui')
const notice = document.querySelector('#notice')
const profileKey = 'rail-rush.profile.v1'
const triangleCapacity = 8192, cueCapacity = 64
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

// Original 32-unit sticker drawings shared by the dock, shop and HUD.
const symbols = {
  coin:'<circle cx="16" cy="16" r="14" fill="#e87b14"/><circle cx="16" cy="14.5" r="12.4" fill="#ffe84e" stroke="#fffaad"/><circle cx="16" cy="15" r="9" fill="#ffad12" stroke="#ec7714"/><path fill="#fff862" stroke="none" d="m18 6-8 11h5l-1 7 8-12h-5z"/><path stroke="white" d="M5 13Q6 6 13 4"/>',
  key:'<g transform="rotate(42 16 16)" fill="#48eaff"><path d="M13 15h6v5h4v4h-3v2h3v4H13z"/><circle cx="16" cy="10" r="8"/><circle cx="16" cy="10" r="3.2" fill="#176ac7"/><path d="M11 9q1-4 5-4m0 14v8" stroke="white"/></g>',
  trophy:'<path fill="#ffa219" d="M9 6H2q0 12 10 12h8q10 0 10-12h-7v4h3q0 4-6 4h-8q-6 0-6-4h4zM14 18v6l-5 2v3h14v-3l-5-2v-6z"/><path fill="#ffe534" d="M7 3h18q0 18-9 18T7 3Z"/><path fill="#f57d0b" stroke="none" d="m16 6 1.6 3.5 4 .6-3 2.7.6 4-3.2-2-3.3 2 .6-4-3-2.7 4-.6z"/><path stroke="#fff" d="M10 6h7"/>',
  missions:'<g transform="rotate(8 16 16)"><rect x="5" y="4" width="22" height="26" rx="4" fill="#fc853a"/><rect x="8" y="7" width="16" height="20" rx="2" fill="#fffcdf" stroke="none"/><rect x="11" y="2" width="10" height="6" rx="2" fill="#a9ecff"/><path d="m11 17 3 4 7-9" stroke="#079a62" stroke-width="3.5"/></g>',
  shop:'<path d="M5 12h22v16H5z" fill="#ffcb43"/><path d="M4 5h24l2 8q-2 6-7 2-4 4-7 0-4 4-7 0-4 4-7-2z" fill="#ff4568"/><path fill="#fff8d9" stroke="none" d="M10 6h4v7q-3 5-6 0zm9 0h4l2 7q-3 5-6 0z"/><path d="M12 28v-9h8v9" fill="#2e96f7"/><path d="M3 29h26"/>',
  runners:'<path fill="#85422b" d="M5 12Q3 23 8 24l5 5h8l6-12Z"/><path fill="#ffba76" d="M8 17Q3 14 5 21l4 2q2 6 9 6 9 0 9-12v-5H11z"/><path fill="currentColor" d="M6 15Q5 1 18 2q10 1 10 13L11 14 2 17Q0 14 6 11z"/><path fill="#fff5c6" d="M15 14q0-8 8 0z"/><path d="M15 18v2m8-2v2m-6 4q3 2 5-1"/><path stroke="#fff9" d="M10 8q1-3 6-3"/>',
  boards:'<g transform="rotate(-39 16 16)"><rect x=".8" y="10" width="30.4" height="14" rx="7" fill="#485fc5"/><rect x=".8" y="8" width="30.4" height="13" rx="6.5" fill="currentColor"/><path d="M7 10v9m18-9v9" stroke-width="3"/><path d="m19 8-9 8h6l-3 6 10-9h-6z" fill="#fff176" stroke-width=".8"/><path stroke="#fff" d="M3.5 14q0-2 2-3"/></g>',
  cities:'<circle cx="16" cy="16" r="14" fill="#3ae2ff"/><path stroke="none" fill="#08a3e8" d="M3 18Q18 27 27 9 30 27 14 29 4 27 3 18"/><path stroke="#137c70" stroke-width="1.1" fill="#98ec42" d="m5 10 6-6 8 1-1 5-6 1v4l-4-1zm17 2 7 2-1 8-5 3-2-5-3-3zm-16 5 9 2 2 4-4 6-5-4z"/><path d="M6 12q2-5 9-7" stroke="#fffc"/>',
  settings:'<path d="M13 2h6l1 4 3 1 4-1 3 5-3 4v2l3 4-3 5-4-1-3 2-1 3h-6l-1-3-3-2-4 1-3-5 3-4v-2l-3-4 3-5 4 1 3-1Z" fill="#c4ddff"/><circle cx="16" cy="16" r="8" fill="#829ec7" stroke="white"/><circle cx="16" cy="16" r="5" fill="#2998e7"/>',
  play:'<path fill="white" stroke-width="3" d="M6 5q0-3 3-2l19 11q3 2 0 4L9 29q-3 1-3-2z"/>',
  pause:'<rect x="5" y="4" width="8" height="24" rx="2.5" fill="white"/><rect x="19" y="4" width="8" height="24" rx="2.5" fill="white"/>',
  close:'<path stroke="white" stroke-width="6" d="m7 7 18 18M7 25 25 7"/>',
  star:'<path d="m16 1 5 9 10 2-7 8 1 10-9-5-9 5 1-10-7-8 10-2z" fill="#ffab0b"/><path stroke="none" fill="#fff156" d="m16 4 4 8 8 1-6 4-13 3-5-7 8-1z"/><path stroke="white" d="m13 13 3-6"/>',
  rocket:'<g transform="rotate(36 16 16)"><path fill="#ff6527" d="M11 20h10l-5 11z"/><path fill="#fff962" stroke="none" d="M14 21h4l-2 6z"/><path fill="#ff4356" d="m11 13-5 4-1 8 9-5h4l9 5-1-8-5-4z"/><path fill="#f5fcff" d="M16 1Q7 7 11 21h10Q25 7 16 1Z"/><circle cx="16" cy="12" r="3.4" fill="#1fcbff"/></g>',
  jet:'<path fill="#ff9f12" d="m5 18 5 12 4-12zm13 0 4 12 5-12z"/><rect fill="#ee485c" x="5" y="5" width="9" height="16" rx="4"/><rect fill="#ee485c" x="18" y="5" width="9" height="16" rx="4"/><rect fill="#69e4fc" x="10" y="8" width="12" height="10" rx="2"/>',
  shoe:'<path fill="#fe5344" d="m7 5 10 2q1 8 10 10l2 7H3z"/><path fill="#fff" d="M3 22h26v5H3z"/><path stroke="#fffdc0" d="m15 14 4-2m0 5 3-2"/>',
  magnet:'<path fill="#ff4359" d="M5 5h7v13a4 4 0 0 0 8 0V5h7v13a11 11 0 0 1-22 0z"/><path fill="#a7ebff" d="M5 5h7v6H5zm15 0h7v6h-7z"/>',
  double:'<text x="2" y="23" font-size="21" font-weight="1000" stroke-width="3" paint-order="stroke" fill="#ffdb30">2×</text>',
  shield:'<path fill="#38c9ff" d="m16 2 12 5q0 17-12 23Q4 24 4 7z"/><path fill="#bffffa" stroke="none" d="M16 6 8 9q0 11 8 17z"/>',
  pogo:'<g transform="rotate(25 16 16)"><path d="M16 5v24M9 5h14M9 20h14" stroke-width="5"/><path stroke="#ffbf1e" stroke-width="4" d="M16 9v11"/><path d="M13 24h6m-6 3h6" stroke="#16a7ff"/></g>',
  box:'<path fill="#af54fa" d="M5 8h22v20H5z"/><path fill="#ffd337" d="M3 5h26v7H3zM13 5h6v23h-6z"/>'
}
const icon = (name,color='#ff614e') => `<svg aria-hidden="true" style="color:${color}" viewBox="0 0 32 32" fill="none" stroke="#172b4d" stroke-width="1.9" stroke-linejoin="round" stroke-linecap="round">${symbols[name]}</svg>`
const chip = (name,n) => `<span class="chip ${name}" aria-label="${name==='trophy'?'Best score':name} ${n}">${icon(name,'#74f868')}${name==='trophy'?'<small>BEST</small>':''}${fmt(n)}</span>`
const button = (op,arg,label,style='',disabled=false) => `<button class="${style}" data-op="${op}" data-arg="${arg}" ${disabled?'disabled':''}>${label}</button>`
const action = (id,label,style='') => button(0,id,label,style)
function home(u) {
  const navigation = [['Missions',10],['Shop',7],['Runners',8],['Boards',9],['Cities',11],['Settings',12]]
  return `<div class="top">${chip('trophy',u[4])}<div class="stats">${chip('coin',u[6])}${chip('key',u[7])}${chip('boards',u[8])}</div></div>
    ${document.querySelector('#logo').innerHTML}
    ${button(1,0,icon('play')+' TAP TO PLAY','play')}
    <nav aria-label="Rail yard">${navigation.map(([label,id])=>button(4,id,icon(label.toLowerCase(),id===8?'#ff4859':'#86f047')+label)).join('')}</nav>`
}

const runners = ['Dash','Nova','Volt','Jade','Blaze','Echo','Pixel','Apex']
const boards = ['Classic Railer','Sky Hopper','Low Rider','Nitro Bolt','Turbo Glide','Twin Wing','Aero Float','Blink Rail']
const abilities = ['Crash shield','Super jump','Stay low','Super speed','Speed boost','Double jump','Smooth drift','Zap sideways']
const colors = ['#ff6826','#1be3df','#ff4782','#a16bff','#b0f226','#ffc734','#3179ff','#fcf8ff']
const cities = ['Sunny Yard','Starfall Junction','Ember Foundry','Overgrowth Line','Cobalt Terminus','Duskbell Crossing']
const cityColors = ['#1fa2ff,#ffd24a','#864efb,#ed4ceb','#c04c23,#ffaf48','#156465,#81b9c0','#002e7f,#478cf0','#998bdb,#ffb9ab']
const modes = ['Classic','Time Attack','Floor Is Lava','Mystery Hurdles']
const modeTips = ['Run as far as you can','Collect time bonuses to stay in the race','Keep clear of the molten track','Watch for gates that change shape']
const powers = ['Jetpack','Sneakers','Magnet','2× Multiplier','Hoverboard','Shield','Pogo']
const powerIcons = ['jet','shoe','magnet','double','boards','shield','pogo']
const powerColors = ['#ff9135','#46ed9a','#ff4052','#ffce23','#78f442','#41edff','#f080ff']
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
    const label = selected?'Equipped':owned?'Equip':'Buy '+price(costs[i])
    const art = icon(isBoard?'boards':'runners',colors[(i+Number(isBoard))%8])
    return row(name,isBoard?abilities[i]:'',button(isBoard?10:9,i,label,'primary compact',selected),art,selected)
  }).join(''),u)
}
function shop(u) {
  const costs = [300,2000,3000,500]
  const upgrades = [500,1500,3000,6000,12000,25000]
  const items = goods.map((name,i)=>row(name,i===3?'Opens immediately':'Owned · '+fmt(u[i+8]),
    button(7,i,'Buy '+price(costs[i]),'primary compact'),icon(['boards','rocket','star','box'][i]))).join('')
  const levels = powers.slice(0,4).map((name,i)=>{
    const level = u[54+i]
    const duration = (i?[10,11.5,13.4,15.8,19,24,30]:[8,9,10.5,12.5,15,19,25])[level]
    const pips = Array.from({length:7},(_,k)=>`<i class="${k<=level?'on':''}"></i>`).join('')
    return row(name,`${duration}s <span class="pips">${pips}</span>`,button(8,i,level>=6?'Max':price(upgrades[level]),'compact primary',level>=6),icon(powerIcons[i]))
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
  const select = (op,i,active) => button(op,i,active?'Selected':'Select','primary compact',active)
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
    <div class="tally">
      <div class="score"><span class="mult">${icon('star')}<span id="multi"></span></span><span id="score"></span></div>
      <span class="chip run-coins">${icon('coin')}<span id="coins"></span></span>
    </div></div>
    <div class="gear">
      <div id="powers">${powers.map((label,i)=>`<div class="meter" style="--fill:${powerColors[i]}">
        ${icon(powerIcons[i],powerColors[i])}<span>${i===3?'Double':label}${meter(1)}</span></div>`).join('')}</div>
      <div class="boosts">${['rocket','star'].map((name,i)=>action(7+i,icon(name)+'<small></small><b></b>')).join('')}</div>
    </div>
    ${action(5,icon('boards','#89fa3e')+'<span class="board-label"></span>','board-quick')}`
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
const timerWords = [24,26,28,30,32,34,35]
function setLabel(el,value) {
  if (el.textContent!==value) el.textContent=value
}
function setHidden(element,hidden) {
  if (element.hidden!==hidden) element.hidden=hidden
}
function showBoard(count,seconds,cooldown,flying) {
  const {board,boardLabel}=run
  const active=seconds>0, cooling=cooldown>0
  const unavailable=!count || flying
  const disabled=active || cooling || unavailable
  const label=active || cooling ? Math.ceil(active?seconds:cooldown)+'s' : '×'+count
  // The 30-second active ring drains. The five-second cooldown refills it.
  const progress=Math.round(100*(active?seconds/30:1-cooldown/5))+'%'
  if (board.style.getPropertyValue('--progress')!==progress) board.style.setProperty('--progress',progress)
  const status=`Hoverboard ${active?'active':cooling?'cooldown':unavailable?'unavailable':'ready'} ${label}`
  if (board.title===status) return
  board.disabled=disabled
  board.classList.toggle('empty',unavailable && !active && !cooling)
  board.style.setProperty('--ring',active?'#79f741':cooling?'#ffad22':'#7aeaff')
  board.title=status
  board.setAttribute('aria-label',status)
  setLabel(boardLabel,label)
}
function show(game,force=false) {
  const {u,f} = game
  if (screen!==u[0] || force) {
    const offset = screen===u[0] ? ui.querySelector('.scroll')?.scrollTop : 0
    if (screen!==-1) game.persist()
    screen = u[0]
    canvas.classList.toggle('home',screen===0)
    canvas.classList.remove('stumble')
    ui.innerHTML = overlay(u)
    if (offset) ui.querySelector('.scroll').scrollTop = offset
    if (screen===1 || screen===2) {
      run = {
        score:ui.querySelector('#score'), coins:ui.querySelector('#coins'), multi:ui.querySelector('#multi'),
        clock:ui.querySelector('#clock'), danger:ui.querySelector('.danger'),
        pause:ui.querySelector('.pause'), board:ui.querySelector('.board-quick'), boardLabel:ui.querySelector('.board-label'),
        meters:[...ui.querySelectorAll('.meter')], offers:[...ui.querySelectorAll('.boosts button')]
      }
      run.pause.hidden=run.board.hidden=screen!==2
      run.clock.hidden=u[1]!==1
    } else run=null
  }
  if (screen===1 || screen===2) {
    setLabel(run.score,String(u[3]).padStart(6,'0'))
    setLabel(run.coins,fmt(u[5]))
    setLabel(run.multi,'×'+u[12])
    run.multi.parentElement.classList.toggle('double',f[30]>0)
    if (!run.clock.hidden) setLabel(run.clock,Math.ceil(f[23])+'s')
    if (run.danger.hidden !== (f[36]<=0)) {
      run.danger.hidden = f[36]<=0
      canvas.classList.toggle('stumble',f[36]>0)
    }
    run.meters.forEach((el,i)=>{
      const left = f[timerWords[i]]
      setHidden(el,left<=0)
      if (left>0) {
        const max = i<4 ? f[timerWords[i]+1] : i===6 ? 2.8 : 30
        el.querySelector('i').style.width = Math.min(100,100*left/Math.max(0.1,max))+'%'
      }
    })
    run.offers.forEach((el,i)=>{
      const tier=u[41+i]+1, count=u[9+i]
      const hide=screen!==2 || f[22]<=0 || tier>3 || !count
      setHidden(el,hide)
      if (hide || el.dataset.count===String(count)) return
      el.dataset.count=count
      el.title=`${goods[i+1]} · Tier ${tier} · ${count} left (${i+1})`
      el.setAttribute('aria-label',el.title)
      el.querySelector('small').textContent='T'+tier
      el.querySelector('b').textContent='×'+count
    })
    showBoard(u[8],f[32],f[33],f[24]>0 || f[35]>0)
  } else if (screen===4) {
    setLabel(ui.querySelector('.count'),String(Math.max(1,Math.ceil(f[19]))))
  } else if (screen===5) {
    const ring = ui.querySelector('.ring')
    setLabel(ring,String(Math.max(0,Math.ceil(f[20]))))
    ring.style.setProperty('--progress',Math.min(100,20*f[20])+'%')
  }
}

// Original Web Audio patches. Schedule short envelopes on the audio clock so
// successive pickups stay distinct even when several cues arrive in one tick.
class Synth {
  unlock() {
    if (!window.AudioContext && !window.webkitAudioContext) return
    if (!this.ctx) {
      const Context=window.AudioContext || window.webkitAudioContext
      const c = this.ctx = new Context({latencyHint:'interactive'})
      // A short, mellow brass patch with a strong second and third harmonic.
      this.horn=c.createPeriodicWave(new Float32Array(8),Float32Array.of(0,1,.67,.53,.24,.16,.09,.05))
      this.noise = c.createBuffer(1,c.sampleRate,c.sampleRate)
      const samples = this.noise.getChannelData(0)
      for (let i=0;i<samples.length;i++) samples[i] = Math.random()*2-1
      this.master = c.createDynamicsCompressor()
      this.master.connect(c.destination)
      this.music = c.createGain()
      this.music.gain.value = 0
      this.nextCoin = 0
      this.filter = c.createBiquadFilter()
      this.filter.type = 'lowpass'
      this.music.connect(this.filter).connect(this.master)
      this.step = 0
      this.next = c.currentTime
    }
    if (this.ctx.state==='suspended') this.ctx.resume().catch(()=>{})
  }
  sound(bus,at,type,from,to,duration,amount,attack=.006,hold=0) {
    const c=this.ctx, amp=c.createGain()
    const noise=type==='noise'
    const source=noise?c.createBufferSource():c.createOscillator()
    const voice=noise?c.createBiquadFilter():source
    if (noise) {
      source.buffer=this.noise
      voice.type='bandpass'
      voice.Q.value=.82
      source.connect(voice)
    } else if (type==='horn') source.setPeriodicWave(this.horn)
    else source.type=type
    voice.frequency.setValueAtTime(from,at)
    voice.frequency.exponentialRampToValueAtTime(to,at+duration)
    const peak=at+Math.min(attack,duration*.75)
    amp.gain.setValueAtTime(0,at)
    amp.gain.linearRampToValueAtTime(amount,peak)
    if (hold) amp.gain.setValueAtTime(amount,peak+hold)
    amp.gain.exponentialRampToValueAtTime(.0001,at+duration)
    voice.connect(amp).connect(bus)
    source.start(at)
    source.stop(at+duration+.01)
  }
  whistle(bus,t,volume,start) {
    const c=this.ctx, pulse=c.createGain(), trill=c.createOscillator(), depth=c.createGain()
    // One pea modulates both chambers in phase.
    pulse.gain.value=.64
    trill.frequency.value=32
    depth.gain.value=.36
    trill.connect(depth).connect(pulse.gain)
    pulse.connect(bus)
    const duration=start ? .48 : .27
    trill.start(t)
    trill.stop(t+duration)
    this.sound(pulse,t,'sine',2800,2850,duration,volume*.082,.018,duration-.11)
    this.sound(pulse,t+.006,'sine',3040,3100,duration-.01,volume*.056,.02,duration-.12)
    this.sound(pulse,t,'noise',4300,2600,duration,volume*.08,.02,duration-.12)
  }
  brass(bus,t,hz,level,length) {
    this.sound(bus,t,'horn',hz*.99,hz*1.01,length,level,.016,length*.34)
    this.sound(bus,t+.009,'triangle',hz*2.01,hz*2,length*.85,level*.28,.012)
  }
  cue(kind,pitch,volume,pan) {
    const c=this.ctx
    if (!c) return
    const bus=c.createStereoPanner()
    bus.pan.value=Math.max(-1,Math.min(1,pan))
    bus.connect(this.master)
    const t=c.currentTime
    const tone=(from,to,duration,type='sine',level=1,delay=0,attack=.006,hold=0)=>
      this.sound(bus,t+delay,type,from,to,duration,volume*.26*level,attack,hold)
    const hiss=(from,to,duration,level=1,delay=0,attack=.006)=>tone(from,to,duration,'noise',level,delay,attack)
    const notes=(root,steps,interval=.066)=>steps.forEach((n,i)=>{
      const f=root*2**(n/12)
      tone(f,f,.29,'triangle',.68,i*interval)
      tone(f*2,f*2,.16,'sine',.24,i*interval)
    })
    switch(kind) {
      case 1:
        hiss(1250,6700,.1,.93,0,.041)
        hiss(5100,530,.14,.86,.046)
        break
      case 2: case 3: {
        const high=kind===3, peak=high?1110:640
        tone(188,peak,high ? .26 : .16,'triangle',.84,0,.009,high ? .16 : .09)
        tone(peak,peak*.78,.14,'sine',.5,high ? .25 : .15)
        if (high) hiss(820,4700,.35,.48)
        break
      }
      case 4: tone(130,52,.11); hiss(500,90,.12); break
      case 5:
        hiss(2800,310,.27,1.2,0,.036)
        hiss(1300,180,.19,.7,.12)
        tone(156,65,.23,'triangle',.66)
        break
      case 6: {
        // Spread simultaneous pickups slightly so the mallet attacks stay clear.
        const delay=Math.min(.08,Math.max(0,this.nextCoin-t))
        this.nextCoin=t+delay+.022
        const n=pitch%15
        const f=523.251*2**(Math.floor(n/5)+[0,2,4,7,9][n%5]/12)
        tone(f,f,.31,'sine',.95,delay,.002)
        tone(f*2,f*2,.17,'sine',.38,delay,.002)
        tone(f*4.01,f*4,.072,'sine',.13,delay,.001)
        hiss(4600,1500,.035,.17,delay)
        break
      }
      case 7: notes(523.25,[0,4,7,14,16]); notes(1046.5,[7,12,16],.088); break
      case 8: notes(415,[7,4,0,-5]); break
      case 9:
        tone(165,42,.22,'sine',1.4)
        tone(90,615,.36,'horn',.67,.01,.018,.12)
        hiss(260,5600,.34,.94,0,.071)
        break
      case 10:
        hiss(5900,180,.51,1.4)
        tone(530,57,.12,'triangle',.91)
        tone(142,36,.42,'sine',1.3,.027)
        break
      case 11:
        this.whistle(bus,t,volume,pitch===2)
        if (pitch!==2) { tone(170,46,.27,'triangle',1.1); hiss(700,100,.19) }
        break
      case 12: hiss(2100,80,.81,2); tone(220,28,.66,'sawtooth',.65); break
      case 13: notes(392,[0,5,9,12,17],.094); break
      case 14: hiss(280,6500,.83,1,0,.15); tone(80,860,.75,'triangle'); break
      case 15: notes(494,[0,7,12]); break
      case 16:
        bus.pan.linearRampToValueAtTime(pan>0?-.76:.76,t+.82)
        hiss(400,3200,.77,1.35,0,.31)
        hiss(2600,140,.61,1.48,.3)
        tone(135,54,.94,'horn',.83,0,.32,.12)
        tone(88,34,.95,'sine',1.28,0,.33,.12)
        break
      case 17: case 19: {
        const call=kind===19?[0,4,7,12,9,14,16]:[4,7,12,16]
        call.forEach((n,i)=>{
          const last=i===call.length-1
          const f=261.63*2**(n/12)
          this.brass(bus,t+i*.11,f,volume*.16,last ? .57 : .18)
          if (last) this.brass(bus,t+i*.11,f*.75,volume*.1,.52)
        })
        break
      }
      case 18: tone(290,770,.21); notes(523,[7,2,12,16]); break
      case 20: tone(720,550,.076,'triangle',.6); break
      case 21: notes(587,[0,7,14]); break
    }
  }
  // Four bars of syncopated bass and brass. Odd sixteenths land slightly late.
  groove(time,step) {
    const bar=step>>4, beat=step%16
    const play=(type,a,b,d,g,offset=0)=>this.sound(this.music,time+offset,type,a,b,d,g)
    if ([0,6,10].includes(beat) || (bar%2?beat===15:beat===3)) {
      play('sine',164,43,.29,.78)
      play('noise',3400,670,.04,.16)
    }
    if (beat===4 || beat===12 || (bar===3 && beat===14)) {
      play('triangle',212,129,.16,.29)
      play('noise',3800,1290,.185,.49)
      play('noise',2200,980,.106,.26,.022)
    }
    if (beat%2===0 || beat===7 || beat===15)
      play('noise',10200,6400,beat===14 ? .16 : .062,beat%4===2 ? .18 : .094)
    const root=[65.406,87.307,73.416,98][bar]
    const bass={0:0,3:12,6:7,8:0,10:12,13:7,15:bar===3?-5:2}[beat]
    if (bass!==undefined) {
      const f=root*2**(bass/12)
      this.sound(this.music,time,'triangle',f*1.12,f,.2,.43,.005,.056)
      play('horn',f*2,f*1.99,.104,.1)
    }
    const riff=[
      {2:7,5:12,7:9,11:4}, {1:5,6:9,10:12,14:16},
      {3:14,7:9,9:5,12:2}, {2:7,5:11,6:14,10:17,13:14,15:11}
    ][bar][beat]
    if (riff!==undefined) {
      const f=261.626*2**(riff/12)
      this.brass(this.music,time,f,.14,beat===10 ? .29 : .17)
      this.brass(this.music,time+.17,f,.033,.14)
    }
  }
  update(game) {
    const c=this.ctx
    if (!c) return
    const {u,cues,mix,cueCount}=game
    if (u[59]) for (let i=0;i<cueCount*4;i+=4) this.cue(cues[i],cues[i+1],mix[i+2],mix[i+3])
    const playing=u[0]===1 || u[0]===2
    if (playing) this.started=true
    if (this.playing!==playing || this.enabled!==u[60]) {
      this.playing=playing
      this.enabled=u[60]
      this.filter.frequency.setTargetAtTime(playing?14000:590,c.currentTime,.11)
      this.music.gain.setTargetAtTime(u[60]?(playing ? .41 : .15):0,c.currentTime,.06)
    }
    if (!this.started || !this.enabled || c.state!=='running') return
    this.next=Math.max(this.next,c.currentTime)
    while (this.next<c.currentTime+.12) {
      const step=this.step++%64
      this.groove(this.next+(step%2)*.016,step)
      this.next+=60/132/4
    }
  }
}

function controls(game,synth) {
  let drag, tap = -Infinity
  function cancelGesture() {
    drag=null
    tap=-Infinity
  }
  const send = (op,arg=0) => {
    const {e,h,u}=game
    const before=u[6], queued=u[11]
    cancelGesture()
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
  window.addEventListener('pointerdown',ev=>{
    synth.unlock()
    if (ev.target!==canvas || !ev.isPrimary) cancelGesture()
  },{capture:true,passive:true})
  // Some touch browsers only grant audio playback at the end of a gesture.
  window.addEventListener('pointerup',()=>synth.unlock(),{passive:true})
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
    if ((code==='Enter' || code==='Space') && ev.target.closest?.('button') && (screen===0 || screen>=3 || code==='Enter')) return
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
  canvas.addEventListener('pointerdown',ev=>{
    if (!ev.isPrimary || ev.button!==0) return
    if (screen===0) { send(1); return }
    if (!run) return
    canvas.setPointerCapture(ev.pointerId)
    drag={x:ev.clientX,y:ev.clientY,id:ev.pointerId,t:ev.timeStamp,run}
  })
  function swipe(ev) {
    if (!drag || drag.id!==ev.pointerId || !run) return
    const dx=ev.clientX-drag.x,dy=ev.clientY-drag.y
    if (Math.max(Math.abs(dx),Math.abs(dy))<Math.min(24,innerWidth*0.05)) return
    input(Math.abs(dx)>Math.abs(dy)?(dx<0?1:2):(dy<0?3:4))
  }
  canvas.addEventListener('pointermove',swipe)
  canvas.addEventListener('pointercancel',cancelGesture)
  canvas.addEventListener('pointerup',ev=>{
    swipe(ev)
    if (!drag || ev.pointerId!==drag.id) return
    if (screen===2 && drag.run===run && ev.timeStamp-drag.t<300) {
      if (ev.timeStamp-tap<=300) input(5)
      else tap=ev.timeStamp
    } else tap=-Infinity
    drag=null
  })
  document.addEventListener('visibilitychange',()=>{
    if (document.hidden) {
      cancelGesture()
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
