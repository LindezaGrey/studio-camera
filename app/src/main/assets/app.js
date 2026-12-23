'use strict';
const $ = selector => document.querySelector(selector);
const video = $('video');
let session = sessionStorage.getItem('studio'), player, generation, schema, pending = false;
let lastFrame = 0, lastTime = 0, lastAttempt = 0, requestId = 0;
const fields = new Map();
let rejectedUntil = 0;

function status(message, style = '') {
  $('#status').textContent = message;
  $('#status').className = style;
}
function stopPlayer() {
  if (player) {
    player.destroy();
    player = null;
  }
  generation = null;
}
function preview(data) {
  stopPlayer();
  generation = data.generation;
  lastFrame = lastAttempt = Date.now();
  $('#overlay').hidden = false;
  $('#restart').hidden = true;
  if (!window.mpegts || !mpegts.getFeatureList().mseLivePlayback) {
    $('#overlay').textContent = 'Öffne die Vorschau in Chrome oder Edge.';
    return;
  }
  $('#overlay').textContent = 'Vorschau startet …';
  player = mpegts.createPlayer({type:'mpegts', isLive:true, url:location.origin + data.stream}, {
    enableStashBuffer:false, liveBufferLatencyChasing:true, liveBufferLatencyMaxLatency:1.6,
    liveBufferLatencyMinRemain:.45, autoCleanupSourceBuffer:true, lazyLoad:false
  });
  player.attachMediaElement(video);
  player.load();
  video.play().catch(e => {
    if (e.name === 'NotAllowedError') {
      $('#overlay').hidden = true;
      $('#restart').hidden = false;
    }
  });
}
video.onplaying = () => { $('#overlay').hidden = $('#restart').hidden = true; };
$('#restart').onclick = () => video.play();
$('#full').onclick = () => video.requestFullscreen();
$('#listen').onclick = () => {
  video.muted = !video.muted;
  $('#sound').setAttribute('d', video.muted ? 'm16 10 5 5m0-5-5 5' : 'M16 9q3 3 0 6m3-9q6 6 0 12');
  $('#listen').title = video.muted ? 'Vorschauton einschalten' : 'Vorschauton ausschalten';
  $('#listen').setAttribute('aria-label',$('#listen').title);
};

function visible(key,v) {
  switch (key) {
    case 'direction': return +v.mic >= 0;
    case 'torchLevel': return +v.torch === 1;
    case 'gamma': return +v.tone === 3;
    case 'profile': return +v.tone === 4;
    case 'gain': case 'iso': case 'shutter': return +v.manual === 1;
    case 'lowlight': case 'scene': case 'ev': case 'aeLock': case 'flicker': return +v.manual !== 1;
    case 'distance': return +v.focus === 0;
    case 'red': case 'blue': return +v.wb === 0;
    case 'wbLock': return +v.wb !== 0;
    default: return true;
  }
}

function createField(f, container) {
  const box = document.createElement('div');
  box.className = 'field' + (['size','rate','rotation','mirror'].includes(f.key) ? ' half' : '');
  const id = 'input-' + f.key;
  const label = document.createElement('label');
  label.htmlFor = id;
  label.textContent = f.title;
  box.append(label);
  let input, update;
  if (f.options) {
    input = document.createElement('select');
    for (const [value,name] of Object.entries(f.options)) input.add(new Option(name,value));
    update = v => { input.value = v; };
    box.append(input);
  } else {
    input = document.createElement('input');
    const scale = document.createElement('input');
    const row = document.createElement('div');
    row.className = 'row';
    const value = document.createElement('div');
    value.className = 'value';
    const unit = document.createElement('span');
    input.type = 'number';
    input.min = f.min; input.max = f.max;
    input.step = f.step === 1 ? 1 : 'any';
    scale.type = 'range';
    scale.setAttribute('aria-label',f.title);
    const log = f.key === 'shutter' || f.key === 'iso';
    scale.min = log ? 0 : f.min;
    scale.max = log ? 1000 : f.max;
    scale.step = log ? 1 : f.step;
    update = v => {
      input.value = v;
      scale.value = log ? 1000*Math.log(v/f.min)/Math.log(f.max/f.min) : v;
      unit.textContent = f.factor ? (v*f.factor).toFixed(2) + ' EV' : f.unit;
      if (f.key === 'shutter') label.textContent = f.title + (v > 0 && v < 1000 ? ' · 1/'+Math.round(1000/v)+' s' : '');
      scale.setAttribute('aria-valuetext',v + ' ' + unit.textContent);
    };
    scale.oninput = () => {
      const n = log ? f.min * (f.max/f.min) ** (scale.value/1000) : +scale.value;
      update(Math.min(f.max, Math.max(f.min, +(Math.round(n/f.step)*f.step).toFixed(6))));
    };
    scale.onchange = () => change(f.key, input.value);
    value.append(input,unit);
    row.append(scale,value);
    box.append(row);
  }
  input.id = id;
  input.onchange = () => {
    if (input.value === '' || !input.checkValidity()) {
      input.reportValidity();
      return;
    }
    change(f.key,input.value);
  };
  fields.set(f.key, {box,update});
  container.append(box);
}

function build(data) {
  const groups = new Map();
  const open = new Set([...document.querySelectorAll('#controls details[open]')].map(d=>d.dataset.group));
  if (!schema) open.add('Quelle');
  fields.clear();
  $('#controls').replaceChildren();
  for (const f of data.fields) {
    if (!groups.has(f.group)) {
      const section = document.createElement('details');
      section.dataset.group = f.group;
      section.open = open.has(f.group);
      const title = document.createElement('summary');
      title.textContent = f.group;
      const div = document.createElement('div');
      div.className = 'fields';
      section.append(title,div);
      $('#controls').append(section);
      groups.set(f.group,div);
    }
    createField(f,groups.get(f.group));
  }
}
function render(data, force) {
  $('#pairError').textContent = '';
  $('#pair').hidden = true;
  $('#desk').hidden = false;
  const next = JSON.stringify(data.fields);
  if (schema !== next) { build(data); schema = next; }
  const v = data.values;
  for (const [key,field] of fields) {
    field.box.hidden = !visible(key,v);
    if (force || !field.box.contains(document.activeElement)) field.update(v[key]);
  }
  $('#controls').disabled = $('#reset').disabled = !data.ready;
  status(data.ready ? 'Live' : 'Kamera startet …',data.ready ? 'live' : 'busy');
  if (Date.now() >= rejectedUntil) warn(data.warning);
  const size = v.size.split('x');
  if (v.rotation % 2) size.reverse();
  $('#format').textContent = size.join(' × ') + ' · ' + data.fps.toLocaleString('de-DE') + ' fps';
  $('#readings').textContent = [
    data.iso && 'ISO '+data.iso, data.time && (data.time < 1e9 ? '1/'+Math.round(1e9/data.time)+' s' : data.time/1e9+' s'),
    v.bitrate+' Mbit/s'
  ].filter(Boolean).join(' · ');
  $('#meter').value = Math.sqrt(data.level);
  const url = location.origin + data.stream;
  if ($('#url').value !== url) $('#url').value = url;
  if (!data.ready) {
    $('#overlay').hidden = false;
    $('#overlay').textContent = 'Kamera startet …';
    return;
  }
  if (video.currentTime !== lastTime) { lastTime = video.currentTime; lastFrame = Date.now(); }
  if (generation !== data.generation ||
      (player && $('#restart').hidden && Date.now()-lastFrame>5500 && Date.now()-lastAttempt>6000)) preview(data);
}
function warn(text) {
  $('#warning').hidden = !text;
  $('#warning').textContent = text;
}
async function refresh(key, value) {
  if (!session || (pending && !key)) return;
  const id = ++requestId;
  const headers = {'X-Session':session};
  if (key) {
    rejectedUntil = 0;
    pending = true;
    status('Speichern …','busy');
    headers['X-Field'] = key;
    headers['X-Value'] = value;
  }
  try {
    const response = await fetch('/api',{method:key?'POST':'GET',headers,signal:AbortSignal.timeout(8000)});
    if (id !== requestId) return;
    if (response.status === 401) {
      sessionStorage.removeItem('studio');
      session = null;
      stopPlayer();
      $('#desk').hidden = true;
      $('#pair').hidden = false;
      $('#pin').focus();
      status('Bereit');
      return;
    }
    if (!response.ok) {
      rejectedUntil = Date.now()+4500;
      warn('Einstellung abgelehnt. Prüfe den Wert und versuche es erneut.');
      document.activeElement.blur();
      return;
    }
    const data = await response.json();
    if (id === requestId) render(data,!!key);
  } catch (e) {
    if (id !== requestId) return;
    status('Verbindung getrennt','busy');
    if (!$('#pair').hidden) $('#pairError').textContent = 'Prüfe die Verbindung zum Smartphone.';
    $('#controls').disabled = $('#reset').disabled = true;
    warn('Prüfe den Stream auf dem Smartphone. Die Verbindung wird automatisch wiederhergestellt.');
  } finally { if (id === requestId) pending = false; }
}
function change(key,value) { refresh(key,String(value)); }
$('#pair').onsubmit = async e => {
  e.preventDefault();
  $('#pair button').disabled = true;
  try {
    const response = await fetch('/pair',{method:'POST',headers:{'X-Pin':$('#pin').value},signal:AbortSignal.timeout(6000)});
    if (!response.ok) {
      $('#pairError').textContent = response.status === 429 ? 'Warte 30 Sekunden und versuche es erneut.' : 'Prüfe die PIN auf dem Smartphone.';
      $('#pin').select();
      return;
    }
    session = (await response.json()).session;
    sessionStorage.setItem('studio', session);
    $('#pairError').textContent = $('#pin').value = '';
    await refresh();
  } catch {
    $('#pairError').textContent = 'Prüfe die Verbindung zum Smartphone.';
  } finally { $('#pair button').disabled = false; }
};
$('#url').onclick = () => $('#url').select();
$('#copy').onclick = async () => {
  $('#url').select();
  try {
    if (navigator.clipboard) await navigator.clipboard.writeText($('#url').value);
    else if (!document.execCommand('copy')) throw Error();
    $('#copy').textContent = 'Kopiert ✓';
  } catch { $('#copy').textContent = 'Strg/Cmd + C'; }
  setTimeout(()=>$('#copy').textContent='Kopieren',2200);
};
$('#reset').onclick = () => $('#confirm').showModal();
$('#cancel').onclick = () => $('#confirm').close();
$('#accept').onclick = () => { $('#confirm').close(); change('reset',1); };
async function poll() {
  await refresh();
  setTimeout(poll,document.hidden ? 3000 : 900);
}
poll();
