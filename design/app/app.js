/* ===== StreamDock prototype — interaction (design only, no backend) ===== */
const $ = (s, r=document) => r.querySelector(s);
const $$ = (s, r=document) => [...r.querySelectorAll(s)];

const videos = [
  {t:"Lo-Fi Beats · 24/7 Study & Chill Music", s:"Chillhop Music · 2.1M views", g:"g1", d:"3:12:04"},
  {t:"Top 50 EDM Festival Anthems 2024", s:"ProEDM · 880K views", g:"g2", d:"1:48:22"},
  {t:"iPhone 16 Pro — Full Review & Camera Test", s:"TechZone · 1.4M views", g:"g3", d:"18:35"},
  {t:"How I Edit My Videos (Complete Workflow)", s:"CreatorLab · 640K views", g:"g4", d:"24:10"},
  {t:"Cinematic B-Roll Pack Free Download", s:"FilmmakerPro · 320K views", g:"g5", d:"12:02"},
  {t:"Relaxing Piano Jazz for Work & Focus", s:"JazzLounge · 510K views", g:"g6", d:"2:05:50"},
  {t:"Travel Vlog · Kyoto in 4K 60fps", s:"Wanderlust · 900K views", g:"g7", d:"15:44"},
  {t:"ASMR Tapping & Triggers (No Talking)", s:"CalmSounds · 1.1M views", g:"g8", d:"42:18"},
];

const songs = [
  {t:"Midnight City", s:"M83 · Synthwave", g:"g3"},
  {t:"Sunflower", s:"Post Malone · Pop", g:"g2"},
  {t:"Weightless", s:"Marconi Union · Ambient", g:"g1"},
  {t:"Night Owl", s:"Galimatias · Chill", g:"g6"},
  {t:"Faded", s:"Alan Walker · EDM", g:"g5"},
  {t:"Ocean Eyes", s:"Billie Eilish · Pop", g:"g7"},
];

const platforms = [
  {n:"YouTube", c:"#FF0000", ic:"YT"},
  {n:"Facebook", c:"#1877F2", ic:"f"},
  {n:"Instagram", c:"#E1306C", ic:"IG"},
  {n:"TikTok", c:"#000000", ic:"♪"},
  {n:"Twitter", c:"#1DA1F2", ic:"𝕏"},
  {n:"Vimeo", c:"#1ab7ea", ic:"V"},
  {n:"Dailymotion", c:"#0066DC", ic:"D"},
  {n:"SoundCloud", c:"#FF5500", ic:"◖"},
  {n:"Likee", c:"#FF0050", ic:"L"},
];

/* ---- render helpers ---- */
function vcard(v, i){
  return `<div class="vcard" onclick="openVideo(${i})">
    <div class="vthumb ${v.g}">
      <div class="play">▶</div>
      <div class="dur">${v.d}</div>
      <div class="dl" onclick="event.stopPropagation();download('1080p')">⬇</div>
    </div>
    <div class="vmeta"><div class="t">${v.t}</div><div class="s">${v.s}</div></div>
  </div>`;
}
function row(v, i){
  return `<div class="row" onclick="openVideo(${i})">
    <div class="rthumb ${v.g}">▶<div class="dur">${v.d}</div></div>
    <div class="rinfo"><div class="t">${v.t}</div><div class="s">${v.s}</div></div>
    <div class="ract" onclick="event.stopPropagation();download('1080p')">⬇</div>
  </div>`;
}

function render(){
  $("#homeGrid").innerHTML = videos.slice(0,4).map(vcard).join("");
  $("#homeList").innerHTML = videos.slice(4).map(row).join("");
  $("#trendGrid").innerHTML = videos.map(vcard).join("");
  $("#trendList").innerHTML = videos.slice(0,3).map(row).join("");
  $("#searchList").innerHTML = videos.map(row).join("");
  $("#libGrid").innerHTML = videos.map(vcard).join("");
  $("#favGrid").innerHTML = videos.slice(0,6).map(vcard).join("");
  $("#statusGrid").innerHTML = videos.slice(0,6).map(vcard).join("");
  $("#musicList").innerHTML = songs.map(s=>`<div class="row" onclick="toast('Now playing: ${s.t}')">
      <div class="rthumb ${s.g}" style="border-radius:10px">🎵</div>
      <div class="rinfo"><div class="t">${s.t}</div><div class="s">${s.s}</div></div>
      <div class="ract">▶</div></div>`).join("");
  $("#platTiles").innerHTML = platforms.map(p=>`<div class="tile" onclick="toast('Open ${p.n}')">
      <div class="ic" style="background:${p.c}">${p.ic}</div><div class="nm">${p.n}</div></div>`).join("");
  $("#subList").innerHTML = platforms.slice(0,6).map(p=>`<div class="row" onclick="toast('Open ${p.n}')">
      <div class="rthumb ${['g1','g2','g3','g4','g5','g6'][Math.floor(Math.random()*6)]}">▶</div>
      <div class="rinfo"><div class="t">${p.n} Official</div><div class="s">New video 2h ago</div></div>
      <div class="ract">🔔</div></div>`).join("");
  $("#dlActive").innerHTML = [
    {t:"Lo-Fi Beats · 24/7 Study Radio", p:64, g:"g1"},
    {t:"iPhone 16 Pro — Full Review", p:28, g:"g3"},
  ].map(v=>`<div class="row" style="display:block">
      <div style="display:flex;align-items:center;gap:12px">
        <div class="rthumb ${v.g}">▶</div>
        <div class="rinfo"><div class="t">${v.t}</div><div class="s">${v.p}% · 2.4 MB/s</div></div>
        <div class="ract">⏸</div>
      </div>
      <div class="prog"><i style="width:${v.p}%"></i></div>
    </div>`).join("");
  $("#dlDone").innerHTML = videos.slice(0,3).map(v=>`<div class="row">
      <div class="rthumb ${v.g}">▶</div>
      <div class="rinfo"><div class="t">${v.t}</div><div class="s">✓ Completed · 143 MB</div></div>
      <div class="ract">▶</div></div>`).join("");
}

/* ---- navigation ---- */
const stack = [];
function show(id){
  $$(".screen").forEach(s=>s.classList.remove("active"));
  const el = document.getElementById(id);
  el.classList.add("active");
  el.scrollTop = 0;
  $("#viewport").scrollTop = 0;
}
function go(id){ stack.push(current()); show(id); }
function back(){ if(stack.length){ show(stack.pop()); } else { show("home"); } }
function current(){ return ($(".screen.active")||{}).id || "home"; }
function navTo(id, btn){
  stack.length = 0;
  $$(".nav-item").forEach(n=>n.classList.remove("active"));
  btn.classList.add("active");
  show(id);
}
function openVideo(i){ go("video"); }
function download(q){ go("downloads"); toast("Added to Downloads · "+q); }
function toggleSw(el){ el.classList.toggle("on"); }
function setTab(el, group){ $$("#"+group+" .tab").forEach(t=>t.classList.remove("active")); el.classList.add("active"); }
let toastT;
function toast(msg){
  const t = $("#toast"); t.textContent = msg; t.classList.add("show");
  clearTimeout(toastT); toastT = setTimeout(()=>t.classList.remove("show"), 1600);
}

/* chip selection on home */
$("#homeChips") && $("#homeChips").addEventListener("click", e=>{
  const c = e.target.closest(".chip"); if(!c) return;
  $$("#homeChips .chip").forEach(x=>x.classList.remove("active")); c.classList.add("active");
  toast("Platform: "+c.textContent.trim());
});

render();
