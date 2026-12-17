"use strict";
// Atchou web app: history/gallery, upcoming, send a photo, admin. Plain JS, no build step.

const $ = (sel) => document.querySelector(sel);
const main = $("#main"), nav = $("#nav"), dialog = $("#dialog"), logoutBtn = $("#logout");
const state = { frame: localStorage.getItem("atchou_frame"), token: localStorage.getItem("atchou_token"), cfg: null, admin: false };

function h(tag, attrs, ...kids) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v === false || v == null) continue;
    if (k.startsWith("on")) el.addEventListener(k.slice(2), v);
    else if (k === "class") el.className = v;
    else if (k in el && k !== "list") el[k] = v;
    else el.setAttribute(k, v === true ? "" : v);
  }
  for (const kid of kids.flat()) if (kid != null && kid !== false) el.append(kid.nodeType ? kid : document.createTextNode(kid));
  return el;
}

const render = (...kids) => main.replaceChildren(...kids.flat().filter((k) => k != null && k !== false));

class AuthError extends Error {}

async function api(path, opts = {}, as = "json") {
  const headers = { ...(opts.headers || {}) };
  if (state.token) headers.Authorization = `Bearer ${state.token}`;
  if (opts.json !== undefined) { headers["Content-Type"] = "application/json"; opts.body = JSON.stringify(opts.json); }
  const r = await fetch(path, { ...opts, headers });
  if (r.status === 401 && state.cfg?.auth_required) { signOut(); throw new AuthError(); }
  if (!r.ok) {
    let detail = "L’opération a échoué.";
    try { const j = await r.json(); if (typeof j.detail === "string") detail = j.detail; } catch {}
    throw new Error(detail);
  }
  if (r.status === 204) return null;
  return as === "blob" ? r.blob() : r.json();
}

// <img> cannot send the auth header, so pictures are fetched and shown as blob URLs.
const blobs = new Map();
async function imageUrl(path) {
  if (!blobs.has(path)) blobs.set(path, api(path, {}, "blob").then((b) => URL.createObjectURL(b)));
  return blobs.get(path);
}
const lazy = new IntersectionObserver((entries) => {
  for (const e of entries) if (e.isIntersecting) { lazy.unobserve(e.target); load(e.target); }
}, { rootMargin: "200px" });
function load(img) { imageUrl(img.dataset.src).then((u) => (img.src = u)).catch(() => {}); }
function pic(path, cls, alt = "") {
  const img = h("img", { class: cls, alt, "data-src": path, loading: "lazy" });
  lazy.observe(img);
  return img;
}

// ---------- dates ----------
const fmtDay = new Intl.DateTimeFormat("fr-BE", { weekday: "long", day: "numeric", month: "long" });
const fmtDayTime = new Intl.DateTimeFormat("fr-BE", { weekday: "short", day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });
const cap = (s) => s.charAt(0).toUpperCase() + s.slice(1);
const parseDay = (d) => new Date(`${d}T12:00:00`);
function showOnLabel(v) {
  if (!v) return "";
  return v.includes("T") ? cap(fmtDayTime.format(new Date(v))) : cap(fmtDay.format(parseDay(v)));
}
function ago(iso) {
  if (!iso) return "jamais vu";
  const m = Math.max(0, (Date.now() - new Date(iso)) / 60000);
  if (m < 1) return "vu à l’instant";
  if (m < 60) return `vu il y a ${Math.round(m)} min`;
  if (m < 1440) return `vu il y a ${Math.round(m / 60)} h`;
  return `vu il y a ${Math.round(m / 1440)} j`;
}
function scheduleLine(date, time) {
  if (!date) return "S’affichera à la prochaine place libre du cadre.";
  const day = fmtDay.format(parseDay(date));
  return time ? `S’affichera le ${day} à ${time}.` : `S’affichera le ${day}, réparti sur la journée.`;
}

// ---------- shell ----------
const TABS = [["#/", "Historique"], ["#/upcoming", "Prochainement"], ["#/new", "Envoyer"]];
function renderNav(route) {
  const tabs = [...TABS, ...(state.admin ? [["#/admin", "Admin"]] : [])];
  nav.replaceChildren(...tabs.map(([href, label]) => h("a", { href, "aria-current": route === href ? "page" : false }, label)));
  nav.hidden = false;
  logoutBtn.hidden = !state.cfg?.auth_required;
}

function signOut() {
  state.token = null; state.admin = false;
  localStorage.removeItem("atchou_token");
  blobs.clear();
  nav.hidden = true; logoutBtn.hidden = true;
  route();
}
logoutBtn.addEventListener("click", signOut);

function signInView() {
  const box = h("div", { id: "gbtn" });
  render(h("div", { class: "signin" },
    h("img", { src: "/favicon.svg", alt: "", width: 72, height: 72 }),
    h("h1", {}, "Atchou"),
    h("p", { class: "muted" }, "Connectez-vous avec votre compte Google pour voir et envoyer des images sur le cadre."),
    box, h("p", { class: "error", id: "signin-error", role: "alert" })));
  const init = () => {
    google.accounts.id.initialize({ client_id: state.cfg.google_client_id, callback: onCredential });
    google.accounts.id.renderButton(box, { theme: "outline", size: "large", text: "signin_with", locale: "fr" });
  };
  if (window.google?.accounts) return init();
  const s = h("script", { src: "https://accounts.google.com/gsi/client", async: true });
  s.onload = init;
  s.onerror = () => ($("#signin-error").textContent = "Impossible de charger la connexion Google.");
  document.head.append(s);
}
async function onCredential(resp) {
  try {
    const r = await fetch("/auth/google", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ id_token: resp.credential }) });
    if (!r.ok) throw new Error((await r.json()).detail || "Connexion refusée.");
    state.token = (await r.json()).token;
    localStorage.setItem("atchou_token", state.token);
    start();
  } catch (e) { $("#signin-error").textContent = e.message; }
}

// ---------- history ----------
async function historyView() {
  render(h("h1", {}, "Historique"), h("p", { class: "muted" }, "Chargement…"));
  const frames = await api("/frame-status");
  const fid = pickFrame(frames, true);
  const q = fid ? `?frame=${fid}` : "";
  const [posts, sched] = await Promise.all([api(`/posts${q}`), api(`/schedule?days=30${fid ? `&frame=${fid}` : ""}`)]);
  const planned = new Map(sched.items.map((i) => [i.post_id, i.at]));
  let filter = "all";
  const grid = h("div", { class: "grid" });
  const chips = h("div", { class: "chips", role: "group", "aria-label": "Filtrer" });
  const FILTERS = [["all", "Toutes"], ["queued", "À venir"], ["pinned", "Épinglées"], ["shown", "Déjà affichées"]];
  const keep = (p) => ({ all: true, queued: planned.has(p.id) && !p.shown_at, pinned: p.pinned, shown: !!p.shown_at })[filter];
  const draw = () => {
    for (const b of chips.children) b.setAttribute("aria-pressed", b.dataset.f === filter);
    const list = posts.filter(keep);
    grid.replaceChildren(...(list.length ? list.map(postCard) : [h("p", { class: "muted" }, "Rien à afficher ici.")]));
  };
  function postCard(p) {
    const when = planned.get(p.id) || p.show_on;
    const badges = [
      p.pinned && h("span", { class: "badge" }, "Épinglée"),
      p.exclude_from_rotation && h("span", { class: "badge" }, "Une seule fois"),
      p.shown_at && h("span", { class: "badge teal" }, "Affichée"),
      !p.shown_at && when && h("span", { class: "badge teal" }, `Prévue ${showOnLabel(p.show_on?.includes("T") ? p.show_on : when)}`),
    ];
    return h("button", { class: "post", onclick: () => editDialog(p, reload, frames.find((f) => f.id === fid)) },
      pic(p.image_url, "", `Publication de ${p.sender}`),
      h("div", { class: "body" },
        h("div", {}, p.created_at.slice(0, 10), p.sender && ` · envoyé par ${p.sender}`),
        p.author && p.params?.mode === "drawing" && h("div", { class: "muted small" }, `dessiné par ${p.author}`),
        h("div", { class: "badges" }, badges)));
  }
  const reload = () => route();
  for (const [f, label] of FILTERS) chips.append(h("button", { class: "chip", "data-f": f, onclick: () => { filter = f; draw(); } }, label));
  render(
    h("h1", {}, "Historique"),
    frameSelector(frames, fid, true),
    frames.length > 0 && h("div", { class: "card row between" }, (fid ? frames.filter((f) => f.id === fid) : frames).map(frameLine)),
    chips,
    h("div", { style: "height:1rem" }),
    posts.length ? grid : h("div", { class: "card" }, h("h2", {}, "Le cadre attend sa première image"), h("p", {}, "Envoyez une photo : elle apparaîtra chez les grands-parents.")));
  if (posts.length) draw();
}
// The frame a list is shown for; null means every frame (history only). Remembered between visits.
function pickFrame(frames, allowAll) {
  if (frames.length < 2) return frames[0]?.id ?? null;
  const saved = state.frame === "all" ? "all" : Number(state.frame);
  if (saved === "all" && allowAll) return null;
  return frames.some((f) => f.id === saved) ? saved : frames[0].id;
}
function frameSelector(frames, current, allowAll) {
  if (frames.length < 2) return null;
  const pick = (v) => { state.frame = String(v); localStorage.setItem("atchou_frame", state.frame); route(); };
  const opts = (allowAll ? [["all", "Tous les cadres"]] : []).concat(frames.map((f) => [f.id, f.name]));
  return h("div", { class: "chips", role: "group", "aria-label": "Cadre", style: "margin-bottom:1rem" },
    opts.map(([v, label]) => h("button", { class: "chip", "aria-pressed": String(v === "all" ? current === null : v === current), onclick: () => pick(v) }, label)));
}
function frameLine(f) {
  return h("div", {}, h("span", { class: `dot ${f.online ? "" : "off"}`, "aria-hidden": "true" }),
    h("strong", {}, f.name), " · ", ago(f.last_seen), f.battery_pct != null && ` · batterie ${Math.round(f.battery_pct)} %`,
    !f.online && f.last_seen && h("span", { class: "error" }, " · en retard"));
}

// ---------- edit dialog ----------
function localDate(iso) { return iso ? iso.slice(0, 10) : ""; }
// [frame]: the frame being viewed; deleting only removes the post from it (none: from every frame).
async function editDialog(post, onChange, frame) {
  const authors = await api("/authors").catch(() => []);
  const [d0, t0] = (post.show_on || "").split("T");
  const f = {
    author: h("input", { value: post.author, list: "authors", autocomplete: "off" }),
    showAuthor: h("input", { type: "checkbox", checked: post.show_author }),
    date: h("input", { type: "date", value: d0 || "" }),
    time: h("input", { type: "time", value: t0 || "" }),
    pinned: h("input", { type: "checkbox", checked: post.pinned }),
    once: h("input", { type: "checkbox", checked: post.exclude_from_rotation }),
  };
  const line = h("p", { class: "muted" });
  const err = h("p", { class: "error", role: "alert" });
  const sync = () => {
    f.time.disabled = !f.date.value;
    if (!f.date.value) f.time.value = "";
    line.textContent = scheduleLine(f.date.value, f.time.value);
  };
  f.date.addEventListener("input", sync); f.time.addEventListener("input", sync); sync();
  const save = async () => {
    try {
      await api(`/posts/${post.id}`, { method: "PATCH", json: {
        ...(post.params?.mode === "drawing" ? { author: f.author.value.trim(), show_author: f.showAuthor.checked && !!f.author.value.trim() } : {}),
        show_on: f.date.value ? (f.time.value ? `${f.date.value}T${f.time.value}` : f.date.value) : null,
        pinned: f.pinned.checked, exclude_from_rotation: f.once.checked } });
      dialog.close(); onChange();
    } catch (e) { err.textContent = e.message; }
  };
  const del = async () => {
    const others = post.frames === null || post.frames.length > 1;
    const msg = frame
      ? `Supprimer cette publication du cadre « ${frame.name} » ?${others ? " Les autres cadres la gardent." : ""}`
      : "Supprimer cette publication de tous les cadres ?";
    if (!confirm(msg)) return;
    try { await api(`/posts/${post.id}${frame ? `?frame=${frame.id}` : ""}`, { method: "DELETE" }); dialog.close(); onChange(); } catch (e) { err.textContent = e.message; }
  };
  const img = h("img", { class: "big", alt: `Publication de ${post.sender}` });
  imageUrl(post.image_url).then((u) => (img.src = u));
  dialog.replaceChildren(h("div", { class: "inner" },
    img,
    h("p", { class: "muted small" }, post.created_at.slice(0, 10), post.sender && ` · envoyé par ${post.sender}`),
    ...(post.params?.mode === "drawing" ? [
      h("label", {}, "Dessiné par"), f.author, h("datalist", { id: "authors" }, authors.map((a) => h("option", { value: a }))),
      h("label", { class: "check" }, f.showAuthor, "Afficher « dessiné par » sur l’image")] : []),
    h("label", {}, "Jour d’affichage"), h("div", { class: "row" }, f.date, f.time,
      h("button", { class: "quiet", type: "button", onclick: () => { f.date.value = ""; sync(); } }, "Effacer")),
    line,
    h("label", { class: "check" }, f.pinned, "Garder plus longtemps sur le cadre"),
    h("label", { class: "check" }, f.once, "Ne l’afficher qu’une fois"),
    err,
    h("div", { class: "row between", style: "margin-top:.75rem" },
      h("button", { class: "danger", onclick: del }, "Supprimer"),
      h("div", { class: "row" }, h("button", { class: "quiet", onclick: () => dialog.close() }, "Annuler"), h("button", { onclick: save }, "Enregistrer")))));
  dialog.showModal();
}

// ---------- upcoming ----------
async function upcomingView() {
  render(h("h1", {}, "Prochainement"), h("p", { class: "muted" }, "Chargement…"));
  const frames = await api("/frame-status");
  const fid = pickFrame(frames, false);
  const [sched, posts] = await Promise.all([api(`/schedule?days=14${fid ? `&frame=${fid}` : ""}`), api(`/posts${fid ? `?frame=${fid}` : ""}`)]);
  const byId = new Map(posts.map((p) => [p.id, p]));
  const items = sched.items.filter((i) => byId.has(i.post_id));
  render(
    h("h1", {}, "Prochainement"),
    frameSelector(frames, fid, false),
    frames.length > 0 && h("div", { class: "card row between" }, frames.filter((f) => !fid || f.id === fid).map(frameLine)),
    items.length
      ? h("div", { class: "upcoming" }, items.map((i) => {
          const p = byId.get(i.post_id);
          return h("button", { class: "item", onclick: () => editDialog(p, () => route(), frames.find((f) => f.id === fid)) },
            pic(p.image_url, "", ""),
            h("div", {}, h("strong", {}, cap(fmtDayTime.format(new Date(i.at)))),
              h("div", { class: "muted small" }, i.kind === "queue" ? "Nouvelle image" : "Au hasard dans la rotation", p.sender && ` · ${p.sender}`)));
        }))
      : h("p", { class: "muted" }, "Rien de prévu pour le moment."));
}

// ---------- send ----------
const RATIO = 5 / 3;
async function newView() {
  const s = { file: null, bitmap: null, rot: 0, zoom: 1, cx: 0.5, cy: 0.5, rotated: null, author: "", showAuthor: false, dither: true, pinned: false, once: false, date: "", time: "" };
  const stage = h("canvas", { class: "stage", width: 800, height: 480, "aria-label": "Zone d’affichage : glissez pour cadrer" });
  const zoom = h("input", { type: "range", min: 1, max: 4, step: 0.01, value: 1, "aria-label": "Zoom" });
  const preview = h("img", { class: "preview", alt: "Aperçu sur le cadre" });
  const err = h("p", { class: "error", role: "alert" });
  const line = h("p", { class: "muted" });
  const sendBtn = h("button", { disabled: true }, "Envoyer sur le cadre");
  const fileIn = h("input", { type: "file", accept: "image/*" });
  const ctx = stage.getContext("2d");
  const editor = h("div", { hidden: true }), rest = h("div", { hidden: true });

  const box = () => { // crop box size in rotated-image pixels
    const { width: W, height: H } = s.rotated;
    const [bw, bh] = W / H > RATIO ? [H * RATIO, H] : [W, W / RATIO];
    return [bw / s.zoom, bh / s.zoom, W, H];
  };
  const clamp = () => {
    const [bw, bh, W, H] = box();
    s.cx = Math.min(1 - bw / W / 2, Math.max(bw / W / 2, s.cx));
    s.cy = Math.min(1 - bh / H / 2, Math.max(bh / H / 2, s.cy));
  };
  function rebuildRotated() {
    const b = s.bitmap, swap = s.rot % 180 !== 0;
    const c = document.createElement("canvas");
    c.width = swap ? b.height : b.width; c.height = swap ? b.width : b.height;
    const x = c.getContext("2d");
    x.translate(c.width / 2, c.height / 2); x.rotate((s.rot * Math.PI) / 180);
    x.drawImage(b, -b.width / 2, -b.height / 2);
    s.rotated = c;
  }
  function draw() {
    if (!s.rotated) return;
    clamp();
    const [bw, bh, W, H] = box();
    ctx.drawImage(s.rotated, s.cx * W - bw / 2, s.cy * H - bh / 2, bw, bh, 0, 0, 800, 480);
  }
  const cropValue = () => {
    const [bw, bh, W, H] = box();
    return [(s.cx * W - bw / 2) / W, (s.cy * H - bh / 2) / H, bw / W, bh / H].map((v) => v.toFixed(5)).join(",");
  };
  const form = () => {
    const fd = new FormData();
    fd.append("image", s.file); fd.append("crop", cropValue()); fd.append("rotate", s.rot);
    fd.append("mode", s.dither ? "dither" : "exact");
    return fd;
  };
  let timer = 0, seq = 0;
  function refreshPreview() {
    clearTimeout(timer);
    timer = setTimeout(async () => {
      const mine = ++seq;
      try {
        const b = await api("/preview", { method: "POST", body: form() }, "blob");
        if (mine === seq) preview.src = URL.createObjectURL(b);
      } catch (e) { if (!(e instanceof AuthError)) err.textContent = e.message; }
    }, 350);
  }
  const changed = () => { draw(); refreshPreview(); };

  fileIn.addEventListener("change", async () => {
    s.file = fileIn.files[0]; if (!s.file) return;
    err.textContent = "";
    try { s.bitmap = await createImageBitmap(s.file); } catch { err.textContent = "Cette image ne peut pas être lue."; return; }
    s.rot = 0; s.zoom = 1; s.cx = s.cy = 0.5; zoom.value = 1;
    rebuildRotated(); sendBtn.disabled = false; editor.hidden = rest.hidden = false; changed();
  });
  zoom.addEventListener("input", () => { s.zoom = +zoom.value; changed(); });
  let drag = null;
  stage.addEventListener("pointerdown", (e) => { drag = { x: e.clientX, y: e.clientY }; stage.setPointerCapture(e.pointerId); });
  stage.addEventListener("pointermove", (e) => {
    if (!drag || !s.rotated) return;
    const [bw, bh, W, H] = box(), k = bw / stage.clientWidth;
    s.cx -= ((e.clientX - drag.x) * k) / W; s.cy -= ((e.clientY - drag.y) * k) / H;
    drag = { x: e.clientX, y: e.clientY }; draw();
  });
  const endDrag = () => { if (drag) { drag = null; refreshPreview(); } };
  stage.addEventListener("pointerup", endDrag); stage.addEventListener("pointercancel", endDrag);
  const rotate = (d) => { if (!s.bitmap) return; s.rot = (s.rot + d + 360) % 360; s.cx = s.cy = 0.5; rebuildRotated(); changed(); };

  const check = (label, key, after) => h("label", { class: "check" }, h("input", { type: "checkbox", checked: s[key], onchange: (e) => { s[key] = e.target.checked; (after || refreshPreview)(); } }), label);
  const date = h("input", { type: "date" }), time = h("input", { type: "time", disabled: true });
  const sync = () => { time.disabled = !date.value; if (!date.value) time.value = ""; s.date = date.value; s.time = time.value; line.textContent = scheduleLine(s.date, s.time); };
  date.addEventListener("input", sync); time.addEventListener("input", sync); sync();

  const frameBox = h("div", { class: "chips", style: "margin:.6rem 0" }), picked = new Set();
  api("/frames").then((list) => {
    if (list.length < 2) return;
    list.forEach((f) => picked.add(f.id));
    frameBox.append(...list.map((f) => h("label", { class: "check" }, h("input", { type: "checkbox", checked: true, onchange: (e) => { e.target.checked ? picked.add(f.id) : picked.delete(f.id); } }), f.name)));
    frameLabel.hidden = false;
  }).catch(() => {});
  const frameLabel = h("label", { hidden: true }, "Cadres");

  sendBtn.addEventListener("click", async () => {
    err.textContent = ""; sendBtn.disabled = true; sendBtn.textContent = "Envoi…";
    try {
      const fd = form();
      if (s.date) fd.append("show_on", s.time ? `${s.date}T${s.time}` : s.date);
      if (frameBox.children.length) {
        if (!picked.size) throw new Error("Choisissez au moins un cadre.");
        fd.append("frames", JSON.stringify([...picked]));
      }
      fd.append("pinned", s.pinned); fd.append("exclude_from_rotation", s.once);
      await api("/posts", { method: "POST", body: fd });
      location.hash = "#/";
    } catch (e) { err.textContent = e.message; sendBtn.disabled = false; sendBtn.textContent = "Envoyer sur le cadre"; }
  });

  editor.append(
    stage,
    h("div", { class: "row", style: "margin:.6rem 0" },
      h("button", { class: "quiet", type: "button", onclick: () => rotate(-90) }, "↶ Tourner"),
      h("button", { class: "quiet", type: "button", onclick: () => rotate(90) }, "Tourner ↷"),
      h("label", { class: "row", style: "margin:0;font-weight:400" }, "Zoom", zoom)),
    h("p", { class: "muted small" }, "Glissez l’image pour la cadrer. Le rendu ci-dessous montre les 6 couleurs du cadre."),
    preview);
  rest.append(
    frameLabel, frameBox,
    h("details", { class: "card", style: "margin-top:1rem" }, h("summary", {}, "Options"),
      h("label", {}, "Jour d’affichage"), h("div", { class: "row" }, date, time), line,
      check("Garder plus longtemps sur le cadre", "pinned", () => {}),
      check("Ne l’afficher qu’une fois", "once", () => {}),
      check("Rendu photo détaillé", "dither")),
    err, sendBtn);
  render(h("h1", {}, "Envoyer une image"), h("label", {}, "Photo ou dessin"), fileIn, h("div", { style: "height:1rem" }), editor, rest);
}

// ---------- admin ----------
const xIcon = () => {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 16 16"); svg.setAttribute("width", "14"); svg.setAttribute("height", "14"); svg.setAttribute("aria-hidden", "true");
  const p = document.createElementNS("http://www.w3.org/2000/svg", "path");
  p.setAttribute("d", "M3.5 3.5l9 9m0-9l-9 9"); p.setAttribute("stroke", "currentColor"); p.setAttribute("stroke-width", "1.8"); p.setAttribute("stroke-linecap", "round"); p.setAttribute("fill", "none");
  svg.append(p); return svg;
};
async function adminView() {
  if (!state.admin) { render(h("p", { class: "error" }, "Réservé aux administrateurs.")); return; }
  const o = await api("/admin/overview");
  const err = h("p", { class: "error", role: "alert" });
  const run = async (fn) => { err.textContent = ""; try { await fn(); route(); } catch (e) { if (!(e instanceof AuthError)) err.textContent = e.message; } };
  const save = (patch) => run(() => api("/admin/settings", { method: "PUT", json: patch }));
  const st = o.settings;
  const plural = (n, one, many) => `${n} ${n > 1 ? many : one}`;
  const when = (iso) => new Date(iso).toLocaleString("fr-BE", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });
  const field = (label, control, hint) => h("div", { class: "field" }, h("label", {}, label, control), hint && h("p", { class: "muted small" }, hint));
  const section = (id, title, lead, ...kids) => h("section", { class: "admin-section", id: `adm-${id}` },
    h("div", { class: "section-head" }, h("h2", {}, title), lead && h("p", { class: "muted" }, lead)), kids.flat(Infinity));

  // ----- frames -----
  const tokenBox = h("div");
  const devName = h("input", { placeholder: "ex. salon", "aria-label": "Nom du nouveau cadre", autocomplete: "off" });
  const isRecent = (d) => d.last_seen && Date.now() - new Date(d.last_seen) < 36e5 * 24;
  const devices = o.devices.map((d) => {
    const picked = new Set(d.users);
    const people = [...new Set([...st.allowed_emails, ...picked])];
    const summary = h("p", { class: "muted small", "aria-live": "polite" });
    const showSummary = () => { summary.textContent = picked.size ? `Seuls ${picked.size > 1 ? "ces utilisateurs voient" : "cet utilisateur voit"} ce cadre. Les administrateurs voient tout.` : "Aucun utilisateur choisi : tous les utilisateurs voient ce cadre."; };
    showSummary();
    const chip = (email) => {
      const b = h("button", { class: "chip", type: "button", "aria-pressed": String(picked.has(email)) }, email);
      b.addEventListener("click", async () => {
        const on = !picked.has(email);
        on ? picked.add(email) : picked.delete(email);
        b.setAttribute("aria-pressed", String(on)); showSummary(); err.textContent = "";
        try { await api(`/admin/devices/${d.id}/users`, { method: "PUT", json: { emails: [...picked] } }); }
        catch (e) { on ? picked.delete(email) : picked.add(email); b.setAttribute("aria-pressed", String(!on)); showSummary(); if (!(e instanceof AuthError)) err.textContent = e.message; }
      });
      return b;
    };
    return h("div", { class: "card device" },
      h("div", { class: "row between" },
        h("div", {},
          h("div", { class: "device-name" }, h("span", { class: isRecent(d) ? "dot" : d.last_seen ? "dot off" : "dot idle", "aria-hidden": "true" }), h("strong", {}, d.name)),
          h("div", { class: "badges" },
            h("span", { class: "badge" }, ago(d.last_seen)),
            d.battery_pct != null && h("span", { class: "badge" }, `Batterie ${Math.round(d.battery_pct)} % · ${d.battery_mv} mV`),
            d.expected_wake && h("span", { class: "badge" }, `Réveil ${cap(fmtDayTime.format(new Date(d.expected_wake)))}`))),
        h("button", { class: "danger", onclick: () => confirm(`Révoquer le cadre « ${d.name} » ? Il ne pourra plus se connecter.`) && run(() => api(`/admin/devices/${d.id}`, { method: "DELETE" })) }, "Révoquer")),
      h("h3", {}, "Qui voit ce cadre ?"),
      people.length ? h("div", { class: "chips", role: "group", "aria-label": `Utilisateurs de ${d.name}` }, people.map(chip))
        : h("p", { class: "muted small" }, "Ajoutez d’abord des adresses e-mail autorisées dans « Accès »."),
      summary);
  });
  const addDevice = async () => {
    err.textContent = "";
    try {
      const r = await api("/admin/devices", { method: "POST", json: { name: devName.value } });
      tokenBox.replaceChildren(h("div", { class: "card token-card" }, h("strong", {}, `Jeton du cadre « ${r.name} »`),
        h("p", { class: "muted small" }, "Copiez-le maintenant : il ne sera plus affiché."), h("div", { class: "token" }, r.token),
        h("div", { class: "row" },
          h("button", { class: "quiet", onclick: () => navigator.clipboard?.writeText(r.token) }, "Copier"),
          h("button", { class: "quiet", onclick: () => route() }, "Terminé"))));
    } catch (e) { err.textContent = e.message; }
  };

  // ----- lists (emails, children, slots) -----
  const listEditor = (title, items, key, placeholder, fixed = [], type = "text") => {
    const input = h("input", { placeholder, type, "aria-label": title });
    const add = () => input.value.trim() && save({ [key]: [...items, input.value.trim()] });
    input.addEventListener("keydown", (e) => e.key === "Enter" && add());
    return h("div", { class: "card" }, h("h3", {}, title),
      h("div", { class: "chips" },
        fixed.map((v) => h("span", { class: "chip fixed" }, v, h("span", { class: "badge teal" }, "admin"))),
        items.filter((v) => !fixed.includes(v)).map((v) => h("button", { class: "chip removable", title: "Retirer", "aria-label": `Retirer ${v}`, onclick: () => (key !== "allowed_emails" || confirm(`Retirer ${v} ? Cette personne ne pourra plus se connecter.`)) && save({ [key]: items.filter((x) => x !== v) }) }, v, xIcon())),
        !fixed.length && !items.length && h("span", { class: "muted small" }, "Aucun pour l’instant.")),
      h("div", { class: "row add-row" }, input, h("button", { class: "quiet", onclick: add }, "Ajouter")));
  };

  // ----- planning -----
  const f = {
    ws: h("input", { type: "time", lang: "fr", value: st.window_start }), we: h("input", { type: "time", lang: "fr", value: st.window_end }),
    busy: h("input", { type: "number", min: 5, max: 1440, value: st.busy_interval_min }),
    decay: h("input", { type: "number", min: 1, max: 36500, value: st.decay_half_life_days }),
  };

  // ----- notifications -----
  const nTitle = h("input", { maxlength: 100, placeholder: "ex. Nouvelle version disponible" });
  const nBody = h("textarea", { maxlength: 500, rows: 3, placeholder: "Votre message" });
  const count = h("span", { class: "muted small" }, "0 / 500");
  nBody.addEventListener("input", () => (count.textContent = `${nBody.value.length} / 500`));
  const devCount = (e) => o.push_users[e] || 0;
  const nTo = h("select", {}, h("option", { value: "" }, "Tous les utilisateurs"),
    [...new Set([...st.allowed_emails, ...o.admin_emails])].map((e) => h("option", { value: e }, `${e} (${plural(devCount(e), "appareil", "appareils")})`)));
  const nResult = h("p", { class: "muted small", "aria-live": "polite" });
  const nHistory = h("div", { class: "history" });
  const loadNotifs = () => api("/admin/notifications").then((rows) => nHistory.replaceChildren(
    rows.length ? h("h3", {}, "Derniers envois") : null,
    ...rows.slice(0, 5).map((n) => h("div", { class: "history-item" },
      h("div", { class: "row between" }, h("strong", {}, n.title), h("span", { class: "muted small" }, when(n.created_at))),
      h("div", { class: "badges" },
        h("span", { class: "badge" }, n.target_email || "Tous les utilisateurs"),
        h("span", { class: n.sent ? "badge teal" : "badge" }, n.sent ? plural(n.sent, "envoyée", "envoyées") : "Aucun appareil"),
        n.failed ? h("span", { class: "badge bad" }, plural(n.failed, "échec", "échecs")) : null)))
  )).catch(() => {});
  const sendNotif = async () => {
    err.textContent = ""; nResult.textContent = "";
    try {
      const r = await api("/admin/notifications", { method: "POST", json: { title: nTitle.value, body: nBody.value, email: nTo.value || null } });
      nResult.textContent = r.sent ? `Envoyée à ${plural(r.sent, "appareil", "appareils")}${r.failed ? ` (${plural(r.failed, "échec", "échecs")})` : ""}.` : "Aucun appareil enregistré pour ce destinataire.";
      nTitle.value = nBody.value = ""; count.textContent = "0 / 500"; loadNotifs();
    } catch (e) { if (!(e instanceof AuthError)) err.textContent = e.message; }
  };

  // ----- server + log -----
  const sizeMb = (o.stats.data_bytes / 1e6).toFixed(1);
  const logBox = h("div");
  const logFilters = ["", "/frame"].map((only, i) => h("button", { class: "chip", type: "button", "aria-pressed": String(i === 1), onclick: () => loadLog(only) }, only ? "Cadre seulement" : "Tout"));
  const loadLog = async (only) => {
    logFilters.forEach((b, i) => b.setAttribute("aria-pressed", String(!!i === !!only)));
    logBox.replaceChildren(h("p", { class: "muted" }, "Chargement…"));
    try {
      const rows = await api(`/admin/log?lines=80${only ? `&only=${encodeURIComponent(only)}` : ""}`);
      logBox.replaceChildren(rows.length ? h("div", { class: "table-wrap" }, h("table", {},
        h("thead", {}, h("tr", {}, ["Heure", "Requête", "Code", "Durée", "Appareil"].map((t) => h("th", {}, t)))),
        h("tbody", {}, rows.map((r) => h("tr", {}, h("td", {}, new Date(r.ts * 1000).toLocaleString("fr-BE")),
          h("td", { class: "mono" }, `${r.method} ${r.uri}`), h("td", { class: r.status >= 400 ? "error" : "" }, r.status), h("td", {}, `${r.ms} ms`), h("td", { class: "muted" }, r.ua || r.ip)))))) : h("p", { class: "muted" }, "Aucune entrée."));
    } catch (e) { logBox.replaceChildren(h("p", { class: "error" }, e.message)); }
  };

  const sections = [
    ["frames", "Cadres"], ["notifs", "Notifications"], ["access", "Accès"], ["schedule", "Planning"], ["server", "Serveur"], ["log", "Journal"],
  ];
  const subnav = h("div", { class: "subnav", role: "navigation", "aria-label": "Sections de l’administration" },
    sections.map(([id, label]) => h("button", { class: "chip", type: "button", onclick: () => document.getElementById(`adm-${id}`)?.scrollIntoView({ behavior: matchMedia("(prefers-reduced-motion: reduce)").matches ? "auto" : "smooth", block: "start" }) }, label)));

  render(
    h("h1", {}, "Administration"), subnav, err,
    section("frames", "Cadres", "Les cadres photo connectés et les personnes qui les voient.",
      devices.length ? devices : h("p", { class: "muted" }, "Aucun cadre enregistré."),
      h("div", { class: "card" }, h("h3", {}, "Nouveau cadre"),
        h("div", { class: "row add-row" }, devName, h("button", { onclick: addDevice }, "Ajouter un cadre"))), tokenBox),
    section("notifs", "Notifications", "Envoyez un message sur les téléphones de la famille.",
      o.push_enabled ? h("div", { class: "card" },
        field("Destinataire", nTo),
        field("Titre", nTitle),
        field("Message", nBody), h("div", { class: "counter" }, count),
        h("div", { class: "row" }, h("button", { onclick: sendNotif }, "Envoyer la notification")), nResult, nHistory)
        : h("p", { class: "muted" }, "Notifications non configurées : ajoutez un compte de service Firebase (voir le README du serveur).")),
    section("access", "Accès", "Qui peut se connecter, et les prénoms proposés pour « dessiné par ».",
      h("div", { class: "two-col" },
        listEditor("Adresses e-mail autorisées", st.allowed_emails, "allowed_emails", "prenom@gmail.com", o.admin_emails, "email"),
        listEditor("Prénoms des enfants", st.children, "children", "Prénom"))),
    section("schedule", "Planning", "Quand le cadre change d’image.",
      h("div", { class: "two-col" },
        listEditor("Heures de rotation les jours calmes", st.slots, "slots", "HH:MM", [], "time"),
        h("div", { class: "card" }, h("h3", {}, "Réglages"),
          field("Le cadre ne change d’image qu’entre", h("div", { class: "row" }, f.ws, "et", f.we)),
          field("Intervalle de réveil quand des images attendent (minutes)", f.busy),
          field("Demi-vie de la rotation (jours)", f.decay, "Plus la demi-vie est courte, plus les images récentes sont favorisées."),
          h("button", { onclick: () => save({ window_start: f.ws.value, window_end: f.we.value, busy_interval_min: +f.busy.value, decay_half_life_days: +f.decay.value }) }, "Enregistrer le planning")))),
    section("server", "Serveur", null,
      h("div", { class: "card" },
        h("dl", { class: "facts" }, [[o.stats.posts, "publications"], [o.stats.shown, "déjà affichées"], [o.stats.pinned, "épinglées"], [`${sizeMb} Mo`, "de données"]].map(([v, l]) => h("div", {}, h("dd", {}, String(v)), h("dt", { class: "muted small" }, l)))),
        o.stats.by_sender.length > 0 && h("div", { class: "badges" }, o.stats.by_sender.map((s) => h("span", { class: "badge" }, `${s.sender} : ${s.n}`))),
        h("p", { class: "muted small" }, `Démarré le ${new Date(o.stats.started_at).toLocaleString("fr-BE")}`))),
    section("log", "Journal d’accès", "Les dernières requêtes reçues par le serveur.",
      o.log_available && !o.log_readable ? h("p", { class: "error" }, "Le journal existe mais le serveur n’a pas le droit de le lire (vérifiez ses permissions).")
      : o.log_available ? [h("div", { class: "chips", role: "group", "aria-label": "Filtre du journal" }, logFilters), logBox]
        : h("p", { class: "muted" }, "Journal indisponible sur ce serveur.")));
  if (o.log_available && o.log_readable) loadLog("/frame");
  if (o.push_enabled) loadNotifs();
}

// ---------- router ----------
async function route() {
  if (state.cfg.auth_required && !state.token) return signInView();
  const r = location.hash || "#/";
  renderNav(r);
  try {
    if (r === "#/upcoming") await upcomingView();
    else if (r === "#/new") await newView();
    else if (r === "#/admin") await adminView();
    else await historyView();
  } catch (e) {
    if (e instanceof AuthError) return;
    render(h("h1", {}, "Oups"), h("p", { class: "error" }, e.message || "Impossible de charger la page."), h("button", { onclick: route }, "Réessayer"));
  }
}
window.addEventListener("hashchange", route);

async function start() {
  state.cfg = await (await fetch("/auth/config")).json();
  if (state.cfg.auth_required && !state.token) return route();
  try { state.admin = (await api("/admin/me")).admin; } catch { state.admin = false; }
  route();
}
start();
