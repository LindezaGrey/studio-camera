'use strict';
const $ = selector => document.querySelector(selector);
const video = $('video');
let session = sessionStorage.getItem('studio'), player, generation, schema, pending = false;
let lastFrame = 0, lastTime = 0, lastAttempt = 0, requestId = 0;
const fields = new Map();
let rejectedUntil = 0;

function timeout(ms) {
  if (typeof AbortSignal !== 'undefined' && AbortSignal.timeout) return AbortSignal.timeout(ms);
  if (typeof AbortController === 'undefined') return undefined;
  const controller = new AbortController();
  setTimeout(() => controller.abort(),ms);
  return controller.signal;
}

function status(message, style = '') {
  $('#status').textContent = message;
  $('#status').className = style;
}
function showBattery(percent, charging) {
  const battery = $('#battery');
  battery.hidden = !Number.isInteger(percent) || percent < 0 || percent > 100;
  if (battery.hidden) return;
  const label = 'Smartphone-Akku ' + percent + ' %' + (charging ? ' · Lädt' : '');
  if (battery.title === label) return;
  battery.title = label;
  battery.setAttribute('aria-label', label);
  battery.className = charging ? 'charging' : percent <= 10 ? 'critical' : percent <= 20 ? 'low' : '';
  $('#charge').setAttribute('width', 18 * percent / 100);
  $('#battery span').textContent = percent + ' %';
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
    enableStashBuffer:false, autoCleanupSourceBuffer:true, lazyLoad:false,
    // Catch up gently after small delays. Seek only when the preview falls far behind.
    liveSync:true, liveSyncMaxLatency:.26, liveSyncTargetLatency:.18, liveSyncPlaybackRate:1.06,
    liveBufferLatencyChasing:true, liveBufferLatencyMaxLatency:.55, liveBufferLatencyMinRemain:.21
  });
  player.attachMediaElement(video);
  player.load();
  playPreview();
}
function offerPlayback() {
  $('#overlay').hidden = true;
  $('#restart').hidden = false;
}
function playPreview() {
  const active = player;
  video.play().catch(e => {
    if (player === active && e.name === 'NotAllowedError') offerPlayback();
  });
}
video.onplaying = () => { $('#overlay').hidden = $('#restart').hidden = true; };
$('#restart').onclick = playPreview;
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
    if (f.key === 'direction') {
      const help = document.createElement('small');
      help.id = 'directionHelp';
      input.setAttribute('aria-describedby', help.id);
      box.append(help);
      const hints = [
        'Wähle die Seite, von der du sprichst. Bei „Standard“ entscheidet das Smartphone über die Tonaufnahme.',
        'Für Aufnahmen mit der Frontkamera, wenn du auf das Display schaust.',
        'Für Aufnahmen mit der Hauptkamera, wenn die Rückseite zu dir zeigt.',
        'Wähle oben unter „Mikrofon“ den externen Eingang. Diese Einstellung optimiert die Aufnahme dafür.'
      ];
      update = v => {
        input.value = v;
        if (help.textContent !== hints[v]) help.textContent = hints[v];
      };
    }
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
  $('#controls').textContent = '';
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
let fileSchema, selectedFile;
const locked = new Set(['camera','size','rate','bitrate','rotation','mirror']);
function bytes(n) {
  const scale = n >= 1e9 ? 1e9 : 1e6;
  return (n/scale).toLocaleString('de-DE',{maximumFractionDigits:2})+(scale===1e9?' GB':' MB');
}
function clock(seconds) {
  return [seconds/3600,seconds/60%60,seconds%60].map(n=>String(Math.floor(n)).padStart(2,'0')).join(':');
}
async function fileAction(action, file, button) {
  button.disabled = true;
  $('#fileMessage').textContent = '';
  try {
    const response = await fetch('/files',{method:'POST',headers:{
      'X-Session':session, 'X-Field':action, 'X-Value':file.name
    },signal:timeout(8000)});
    if (!response.ok) throw Error();
    if (action === 'download') {
      const link = document.createElement('a');
      link.href = (await response.json()).url;
      link.download = file.name;
      link.click();
    } else {
      await refresh();
      $('#library summary').focus();
    }
  } catch {
    $('#fileMessage').textContent = 'Prüfe die Verbindung und warte das Ende laufender Downloads ab. Versuche es erneut.';
  } finally { button.disabled = false; }
}
function fileRow(file) {
  const row = document.createElement('div'), label = document.createElement('strong');
  const more = document.createElement('small'), actions = document.createElement('div');
  row.className = 'take';
  actions.className = 'actions';
  const [,day,time,size] = file.name.split('-');
  label.textContent = day.slice(6)+'.'+day.slice(4,6)+'.'+day.slice(0,4)+' · '+time.match(/../g).join(':');
  more.textContent = size.replace('x',' × ')+' · '+bytes(file.bytes)+' · TS';
  label.title = file.name;
  label.append(more);
  const download = document.createElement('button'), remove = document.createElement('button');
  download.textContent = 'Herunterladen';
  download.onclick = () => fileAction('download',file,download);
  remove.textContent = 'Löschen';
  remove.className = 'remove';
  remove.onclick = () => {
    selectedFile = file;
    $('#removeText').textContent = file.name;
    $('#remove').showModal();
  };
  actions.append(download,remove);
  row.append(label,actions);
  return row;
}
$('#keep').onclick = () => $('#remove').close();
$('#delete').onclick = () => {
  $('#remove').close();
  fileAction('delete',selectedFile,$('#delete'));
};
$('#record').onclick = () => {
  $('#record').disabled = true;
  change('record',$('#record').getAttribute('aria-pressed')==='true' ? 0 : 1);
};
function recordings(data) {
  const r = data.recording;
  $('#free').textContent = bytes(r.free)+' frei';
  $('#fileCount').textContent = '('+r.files.length+')';
  const list = JSON.stringify(r.files);
  if (list !== fileSchema) {
    fileSchema = list;
    $('#fileList').textContent = '';
    $('#fileList').append(...r.files.map(fileRow));
    if (!r.files.length) $('#fileList').textContent = 'Noch keine Aufnahmen auf dem Smartphone.';
  }
  const record = $('#record');
  record.setAttribute('aria-pressed',String(r.active));
  record.disabled = !data.ready || r.stopping || (!r.active && r.free <= r.reserve);
  record.textContent = r.stopping ? 'Speichern …' : r.active ? 'Aufnahme stoppen' : 'Lokal aufnehmen';
  const seconds = Math.max(0,r.free-r.reserve)*8/((+data.values.bitrate+.128)*1.04e6);
  $('#recordInfo').textContent = r.active ? clock(r.elapsed/1000)+' · '+bytes(r.bytes)
      : 'ca. '+clock(seconds)+' verfügbar';
  $('#recordError').textContent = r.error || (r.free <= r.reserve ? 'Gib Speicherplatz auf dem Smartphone frei.' : '');
  $('#recordError').hidden = !$('#recordError').textContent;
}

function render(data, force) {
  $('#pairError').textContent = '';
  $('#pair').hidden = true;
  $('#desk').hidden = false;
  recordings(data);
  const next = JSON.stringify(data.fields);
  if (schema !== next) { build(data); schema = next; }
  const v = data.values;
  for (const [key,field] of fields) {
    field.box.hidden = !visible(key,v);
    if (locked.has(key)) {
      field.box.classList.toggle('locked',data.recording.active);
      field.box.title = data.recording.active ? 'Beende zuerst die Aufnahme.' : '';
      for (const control of field.box.querySelectorAll('input,select')) control.disabled = data.recording.active;
    }
    if (force || !field.box.contains(document.activeElement)) field.update(v[key]);
  }
  $('#controls').disabled = !data.ready;
  $('#reset').disabled = !data.ready || data.recording.active;
  status(data.ready ? 'Live' : 'Kamera startet …',data.ready ? 'live' : 'busy');
  showBattery(data.batteryPercent, data.charging);
  if (Date.now() >= rejectedUntil) warn(data.warning);
  $('#format').textContent = data.outputSize
    ? data.outputSize.replace('x', ' × ') + ' · ' + data.fps.toLocaleString('de-DE') + ' fps'
    : '';
  $('#readings').textContent = [
    data.iso && 'ISO '+data.iso, data.time && (data.time < 1e9 ? '1/'+Math.round(1e9/data.time)+' s' : data.time/1e9+' s'),
    v.bitrate+' Mbit/s'
  ].filter(Boolean).join(' · ');
  $('#meter').value = Math.sqrt(data.level);
  const url = (data.address ? 'http://'+data.address+':8080' : location.origin) + data.stream;
  if ($('#url').value !== url) $('#url').value = url;
  if (!data.ready) {
    $('#overlay').hidden = false;
    $('#overlay').textContent = 'Kamera startet …';
    return;
  }
  if (video.currentTime !== lastTime) { lastTime = video.currentTime; lastFrame = Date.now(); }
  // A decoder can keep seeking in a live buffer without displaying a frame.
  if (player && Date.now()-lastAttempt > 5000 && !$('#overlay').hidden) {
    if (video.paused) offerPlayback();
    else if (video.readyState < 2 && video.buffered.length && video.seeking) {
      $('#overlay').textContent = 'Öffne die Vorschau in einem aktuellen Chrome oder Edge.';
    }
  }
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
    const response = await fetch('/api',{method:key?'POST':'GET',headers,signal:timeout(8000)});
    if (id !== requestId) return;
    if (response.status === 401) {
      sessionStorage.removeItem('studio');
      session = null;
      stopPlayer();
      showBattery(null);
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
    showBattery(null);
    status('Verbindung getrennt','busy');
    if (!$('#pair').hidden) $('#pairError').textContent = 'Prüfe die Verbindung zum Smartphone.';
    $('#controls').disabled = $('#reset').disabled = $('#record').disabled = true;
    warn('Prüfe den Stream auf dem Smartphone. Die Verbindung wird automatisch wiederhergestellt.');
  } finally { if (id === requestId) pending = false; }
}
function change(key,value) { refresh(key,String(value)); }
$('#pair').onsubmit = e => {
  e.preventDefault();
  pair({'X-Pin':$('#pin').value});
};
async function pair(headers) {
  $('#pair button').disabled = true;
  try {
    const response = await fetch('/pair',{method:'POST',headers,signal:timeout(6000)});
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
function copyField(input, button) {
  input.onclick = () => input.select();
  button.onclick = async () => {
    input.select();
    try {
      if (navigator.clipboard) await navigator.clipboard.writeText(input.value);
      else if (!document.execCommand('copy')) throw Error();
      button.textContent = 'Kopiert ✓';
    } catch { button.textContent = 'Strg/Cmd + C'; }
    setTimeout(()=>button.textContent='Kopieren',2200);
  };
}
copyField($('#url'), $('#copy'));
copyField($('#options'), $('#copyOptions'));
$('#reset').onclick = () => $('#confirm').showModal();
$('#cancel').onclick = () => $('#confirm').close();
$('#accept').onclick = () => { $('#confirm').close(); change('reset',1); };
async function poll() {
  await refresh();
  setTimeout(poll,document.hidden ? 3000 : 900);
}
const local = new URLSearchParams(location.hash.slice(1)).get('local');
if (local && location.hostname === '127.0.0.1') {
  history.replaceState(null,'',location.pathname);
  pair({'X-Local':local}).finally(poll);
} else poll();
