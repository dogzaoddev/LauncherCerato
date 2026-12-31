"use strict";
const $ = (id) => document.getElementById(id);
const action = (name, value = "") => {
  if (window.Cerato) window.Cerato.action(name, String(value));
};
function formValues(form) {
  const values = {};
  Array.from(form.elements).forEach((field) => {
    if (field.name) values[field.name] = field.value;
  });
  return values;
}
const fmt = (n, d = 0) =>
  Number(n).toLocaleString("pt-BR", {
    minimumFractionDigits: d,
    maximumFractionDigits: d,
  });
const time = (n) =>
  Math.floor(n / 60000) +
  ":" +
  String(Math.floor(n / 1000) % 60).padStart(2, "0");
const date = (d) => d.split("-").reverse().join("/");
const el = (tag, text, cls) => {
  const e = document.createElement(tag);
  if (text != null) e.textContent = text;
  if (cls) e.className = cls;
  return e;
};
const packages = {
  spotify: "com.spotify.music",
  youtube: "com.google.android.youtube",
  waze: "com.waze",
  maps: "com.google.android.apps.maps",
};
const favoriteLabels = { home: "Casa", work: "Trabalho" };
let state = {
    oil: {},
    media: {},
    car: "Cerato 2012",
    shade: 70,
    tabSpeed: true,
    tracking: true,
    maps: true,
    mapsOverlayRight: true,
    wazeOverlayRight: false,
  },
  page = "dash",
  tab = "Navegação",
  lastSettings = "",
  historyData,
  previousTrack = "",
  lastMapSetup = "";
let navigationCollapsed = false, navigationReturnTheme = "classic";
function navigationLayout() {
  const active = state.dashboardTheme === "navigation" && page === "dash";
  document.body.classList.toggle("navigation-dash", active);
  document.body.classList.toggle("navigation-right", active && state.wazeOverlayRight === true);
  document.body.classList.toggle("navigation-map-only", active && navigationCollapsed);
  document.body.style.setProperty("--navigation-shade", String(Math.max(.55, Math.min(.96, .55 + (Number(state.shade ?? 70) / 100) * .41))));
  $("navigationToggle").setAttribute("aria-expanded", String(!navigationCollapsed));
  $("navigationToggle").textContent = navigationCollapsed ? "Mostrar cartões" : "◉  Esconder (só mapa)";
}

function icon(button, name) {
  if (button.dataset.drawn === name) return;
  const img = el("img");
  img.src = "icons/" + name + ".png";
  img.alt = "";
  const label = button.querySelector(".settings-label");
  button.textContent = "";
  button.appendChild(img);
  if (label) button.appendChild(label);
  button.dataset.drawn = name;
}
document
  .querySelectorAll("[data-icon]")
  .forEach((b) => icon(b, b.dataset.icon));
function setShortcutIcons(icons) {
  document.querySelectorAll(".shortcuts button[data-open]").forEach((control) => {
    const source = icons[control.dataset.open];
    const img = control.querySelector("img");
    const fallback = control.querySelector("b");
    if (!source) {
      img.removeAttribute("src");
      img.hidden = true;
      fallback.hidden = false;
      return;
    }
    img.onload = () => {
      img.hidden = false;
      fallback.hidden = true;
    };
    img.onerror = () => {
      img.hidden = true;
      fallback.hidden = false;
    };
    if (img.getAttribute("src") !== source) img.src = source;
  });
}
function set(id, text) {
  if ($(id).textContent !== String(text)) $(id).textContent = text;
}
function replayMotion(node, className) {
  if (document.documentElement.classList.contains("reduce-motion")) return;
  node.classList.remove(className);
  void node.offsetWidth;
  node.classList.add(className);
}

function weatherCondition(code, isDay) {
  if (code === 0) return isDay ? "Céu limpo" : "Noite limpa";
  if (code === 1 || code === 2) return "Parcialmente nublado";
  if (code === 3) return "Nublado";
  if (code === 45 || code === 48) return "Neblina";
  if (code >= 51 && code <= 57) return "Garoa";
  if ((code >= 61 && code <= 67) || (code >= 80 && code <= 82)) return "Chuva";
  if ((code >= 71 && code <= 77) || code === 85 || code === 86) return "Neve";
  if (code >= 95 && code <= 99) return "Trovoadas";
  return "";
}

let lastCinemaRect = null;
function reportCinemaRect(value) {
  if (value === lastCinemaRect) return;
  lastCinemaRect = value; action("cinemaRect", value);
}
function cinemaLayout() {
  const shown = state.dashboardTheme === "cinema" && page === "dash";
  document.body.classList.toggle("cinema-dash", shown);
  $("cinemaPane").hidden = !shown;
  if (!shown) { reportCinemaRect(""); return; }
  set("cinemaSourceLabel", state.cinemaSelected ? (state.cinemaSourceKind === "local" ? "Vídeo local selecionado" : "YouTube selecionado") : "Vídeos · YouTube ou arquivo local");
  set("cinemaParkStatus", state.cinemaPlaying ? "Estacionado" : state.cinemaStationary ? "Parado · confirme" : "Vídeo bloqueado");
  set("cinemaHint", state.cinemaError || (state.cinemaSelected ? (state.cinemaGateReason || "Aguarde o GPS.") : "Escolha YouTube ou um vídeo local. Não é necessário GPS para selecionar."));
  $("cinemaPlay").disabled = false;
  set("cinemaPlay", state.cinemaSelected ? (state.cinemaStationary ? "Confirmar veículo estacionado" : "Ver motivo do bloqueio") : "Escolher fonte");
  const rect = $("cinemaViewport").getBoundingClientRect();
  reportCinemaRect(JSON.stringify({left:rect.left/topLevelWidth(),top:rect.top/topLevelHeight(),width:rect.width/topLevelWidth(),height:rect.height/topLevelHeight()}));
}
function topLevelWidth(){return Math.max(1,window.innerWidth);}
function topLevelHeight(){return Math.max(1,window.innerHeight);}
// Keep panoramic canvas directly under the dashboard. This avoids legacy WebView
// inconsistencies with absolutely-positioned descendants of display:contents.
function positionDashboardMap(theme) {
  const map = document.querySelector(".local-map");
  const stack = document.querySelector(".stack");
  const dash = $("dash");
  if (theme === "navigation" || theme === "horizonte") {
    if (map.parentElement !== dash) dash.insertBefore(map, dash.firstChild);
  } else if (map.parentElement !== stack) {
    stack.insertBefore(map, stack.querySelector(".shortcuts"));
  }
}

function update(s) {
  positionDashboardMap(s.dashboardTheme);
  document.body.classList.toggle("horizonte", s.dashboardTheme === "horizonte");
  if (s.dashboardTheme !== "navigation" && state.dashboardTheme === "navigation") navigationCollapsed = false;
  if (s.dashboardTheme === "navigation" && state.dashboardTheme && state.dashboardTheme !== "navigation") navigationReturnTheme = state.dashboardTheme;
  state = s;
  navigationLayout();
  cinemaLayout();
  document.body.classList.toggle(
    "gryffindor",
    s.dashboardTheme === "gryffindor",
  );
  document.body.classList.toggle(
    "spotify-right",
    s.dashboardTheme === "mirrored",
  );
  document.documentElement.classList.toggle(
    "reduce-motion",
    Boolean(s.reducedMotion || s.systemReducedMotion),
  );
  $("chooseHome").hidden = Boolean(s.homeDefault);
  const m = s.media,
    o = s.oil;
  set(
    "clock",
    new Date().toLocaleTimeString("pt-BR", {
      hour: "2-digit",
      minute: "2-digit",
    }),
  );
  set("network", (s.bluetooth ? "Bluetooth   ·   " : "") + s.network);
  set("car", s.car);
  set("street", s.street || "");
  set("speed", s.speed == null ? "—" : s.speed);
  set("title", m.title || "Spotify");
  set(
    "artist",
    m.artist || (s.mediaAccess ? "Abrir Spotify" : "Conectar player"),
  );
  set("album", m.album || "");
  $("cover").hidden = !m.cover;
  if (m.cover && $("cover").getAttribute("src") !== m.cover)
    $("cover").src = m.cover;
  const duration = m.duration || 0,
    pos = Math.min(duration, m.position || 0);
  $("progress").max = duration || 1;
  $("progress").value = pos;
  set("duration", time(duration));
  set("position", time(pos));
  const track = m.title ? JSON.stringify([m.title, m.artist, m.album]) : "";
  if (page === "dash" && track && previousTrack && track !== previousTrack)
    replayMotion(document.querySelector(".record"), "track-enter");
  previousTrack = track;
  const play = $("play");
  const playIcon = m.playing ? "pause" : "play";
  const playChanged = play.dataset.drawn !== playIcon;
  icon(play, playIcon);
  if (page === "dash" && playChanged)
    replayMotion(play.querySelector("img"), "icon-enter");
  $("play").ariaLabel = m.playing ? "Pausar" : "Reproduzir";
  for (const [id, re] of [
    ["shuffle", /shuffle|aleat/i],
    ["repeat", /repeat|repet/i],
  ]) {
    const cmd = (m.actions || []).find((a) => re.test(a.id + " " + a.name));
    $(id).disabled = !cmd;
    $(id).dataset.media = cmd ? cmd.id : "";
  }
  set("oilValue", o.id ? o.percent + "%" : "Cadastrar");
  set(
    "oilDetail",
    o.id
      ? o.remaining <= 0
        ? "Troca vencida"
        : "Faltam " + fmt(Math.ceil(o.remaining)) + " km"
      : "Informar quilometragem",
  );
  $("oilBar").value = o.percent || 0;
  $("oilBar").classList.toggle("due", o.remaining <= o.warn);
  set("today", fmt(s.today, 1) + " km");
  set("trips", s.trips + (s.trips === 1 ? " viagem ›" : " viagens ›"));
  const radar = updateLocalMap(s);
  set("navigationGps", $("mapGpsStatus").textContent + " · " + (s.offlineMap === "ready" ? ($("mapStatus").textContent || "Mapa offline") : "Mapa não disponível"));
  set("navigationClock", $("clock").textContent);
  const weatherCard = $("weatherCard");
  weatherCard.classList.toggle("radar-warning", Boolean(radar));
  weatherCard.dataset.page = radar ? "" : "weather";
  set("weatherLabel", radar ? "RADAR FIXO" : "CLIMA");
  set(
    "temp",
    radar
      ? radar.limit == null
        ? "Atenção"
        : radar.limit + " km/h"
      : s.temp == null
        ? "—"
        : s.temp + "°",
  );
  set(
    "range",
    radar
      ? radar.distance <= 10
        ? "No ponto"
        : fmt(Math.round(radar.distance / 10) * 10) + " m à frente"
      : s.temp == null
        ? "Aguardando clima"
        : s.weatherTime && Date.now() - s.weatherTime > 3600000
          ? "Última leitura · " +
            new Date(s.weatherTime).toLocaleTimeString("pt-BR", {
              hour: "2-digit",
              minute: "2-digit",
            })
          : "Máx " + s.high + "° · Mín " + s.low + "°",
  );
  set("navLabel", s.maps ? "Abrir Google Maps ›" : "Abrir Waze ›");
  if (page === "weather") renderWeather();
  if (page === "mapSetup") renderMapSetup();
  if (page === "gpsDiagnostics") updateGpsDiagnostics();
  if (page === "settings") {
    const signature = JSON.stringify([
      s.maps,
      s.mapsOverlayRight,
      s.wazeOverlayRight,
      s.offlineMap,
      s.autoNav,
      s.tracking,
      s.tabSpeed,
      s.overlay,
      s.usage,
      s.gps,
      s.mediaAccess,
      s.notifications,
      s.homeDefault,
      s.reducedMotion,
      s.dashboardTheme,
    ]);
    if (signature !== lastSettings) {
      lastSettings = signature;
      renderSettings();
    }
  }
}
function button(text, fn, primary = false) {
  const b = el("button", text, "btn" + (primary ? " primary" : ""));
  b.type = "button";
  b.onclick = fn;
  return b;
}
function surface() {
  const box = el("div", null, "surface");
  $("content").append(box);
  return box;
}
function row(box, label, control) {
  const r = el("div", null, "row");
  r.append(el("span", label), control);
  box.append(r);
}
function pref(key, value) {
  action("pref", JSON.stringify({ key, value }));
}
const headings = {
  oil: "Troca de óleo",
  history: "Histórico de viagens",
  weather: "Clima",
  mapSetup: "Mapas da dashboard",
  gpsDiagnostics: "Diagnóstico do GPS",
  settings: "Configurações",
  vehicle: "Veículo",
  favorites: "Destinos favoritos",
  addresses: "Outros endereços",
  addressForm: "Cadastrar endereço",
};
function openPage(p) {
  if (p !== "dash" && !headings[p]) return;
  page = p;
  navigationLayout();
  if (p === "mapSetup") lastMapSetup = "";
  $("content").classList.toggle("settings-layout", p === "settings");
  $("dash").hidden = p !== "dash";
  $("detail").hidden = p === "dash";
  cinemaLayout();
  $("heading").textContent = headings[p] || "";
  $("content").textContent = "";
  document
    .querySelector("footer [data-page=dash]")
    .classList.toggle("current", p === "dash");
  if (p === "oil") oilForm(false);
  if (p === "history") {
    historyData = null;
    action("history");
  }
  if (p === "weather") renderWeather();
  if (p === "mapSetup") renderMapSetup();
  if (p === "gpsDiagnostics") {
    const box = surface();
    for (const [key, label] of [
      ["gpsStatus", "Estado"],
      ["gpsAccuracy", "Precisão estimada"],
      ["gpsSatellites", "Satélites usados / detectados"],
      ["gpsTime", "Tempo até a primeira posição útil"],
    ]) {
      const value = el("b", "—");
      value.id = key;
      row(box, label, value);
    }
    updateGpsDiagnostics();
  }
  if (p === "vehicle") vehicleForm();
  if (p === "settings") renderSettings();
  if (p === "favorites") favoritesForm();
  if (p === "addresses") renderAddresses();
  if (p !== "dash") replayMotion($("detail"), "page-enter");
}
function backPage() {
  if (page === "dash") return false;
  if (page === "gpsDiagnostics") openPage("settings");
  else openPage(page === "addressForm" ? "addresses" : "dash");
  return true;
}
function favoritesForm() {
  const box = surface();
  const form = el("form");
  const fields = el("div", null, "form-grid");
  for (const [key, label] of Object.entries(favoriteLabels)) {
    const group = el("label", label);
    const input = el("input");
    input.name = key;
    input.type = "text";
    input.maxLength = 240;
    input.placeholder = "Rua, número e cidade";
    input.value = (state.favorites && state.favorites[key]) || "";
    group.append(input);
    fields.append(group);
  }
  const save = el("button", "Salvar destinos", "btn primary");
  save.type = "submit";
  form.append(
    fields,
    el("p", "Deixe o endereço em branco para remover um destino.", "muted"),
    save,
  );
  form.onsubmit = (event) => {
    event.preventDefault();
    action("saveFavorites", JSON.stringify(formValues(form)));
  };
  box.append(form);
  for (const [key, label] of Object.entries(favoriteLabels)) {
    if (state.favorites && state.favorites[key]) {
      row(
        box,
        label,
        button("Navegar", () => action("routeFavorite", key)),
      );
    }
  }
}
function renderAddresses() {
  const box = surface();
  box.append(button("Adicionar endereço", () => addressForm(), true));
  const items = state.addresses || [];
  if (!items.length)
    box.append(
      el("p", "Cadastre um local para abrir a rota com um toque.", "muted"),
    );
  for (const item of items) {
    const line = el("div", null, "row address-row");
    const destination = button(item.name, () =>
      action("routeAddress", item.id),
    );
    destination.classList.add("address-destination");
    destination.append(el("small", item.address, "muted"));
    destination.setAttribute("aria-label", "Navegar para " + item.name);
    const edit = button("Editar", () => addressForm(item));
    edit.setAttribute("aria-label", "Editar " + item.name);
    line.append(destination, edit);
    box.append(line);
  }
}
function addressForm(item) {
  openPage("addressForm");
  if (item) set("heading", "Editar endereço");
  const box = surface();
  const form = el("form");
  const fields = el("div", null, "form-grid");
  for (const [key, label, example, max] of [
    ["name", "Nome do local", "Trabalho 2, Escola, Mercado", 60],
    ["address", "Endereço", "Rua, número e cidade", 240],
  ]) {
    const group = el("label", label);
    const input = el("input");
    input.name = key;
    input.type = "text";
    input.required = true;
    input.maxLength = max;
    input.placeholder = example;
    input.value = (item && item[key]) || "";
    group.append(input);
    fields.append(group);
  }
  const save = el("button", "Salvar endereço", "btn primary");
  save.type = "submit";
  const actions = el("div", null, "address-actions");
  actions.append(save);
  if (item) {
    const remove = button("Remover", () => {
      remove.replaceWith(
        button("Confirmar remoção", () => action("removeAddress", item.id)),
      );
    });
    actions.append(remove);
  }
  form.append(fields, actions);
  form.onsubmit = (event) => {
    event.preventDefault();
    const result = formValues(form);
    result.id = item ? item.id : "";
    action("saveAddress", JSON.stringify(result));
  };
  box.append(form);
}
function oilForm(isNew) {
  $("content").textContent = "";
  const o = state.oil,
    box = surface(),
    form = el("form"),
    grid = el("div", null, "form-grid");
  const currentKm = state.km > 0 || o.id ? Math.floor(state.km || 0) : null;
  if (o.id && !isNew) {
    row(
      box,
      "Odômetro estimado · " + fmt(currentKm) + " km",
      button("Registrar nova troca", () => oilForm(true), true),
    );
  }
  const fields = [
    ["last", "Km da última troca", isNew ? currentKm : o.last],
    ["current", "Km atual do painel", currentKm],
    ["next", "Km da próxima troca", isNew ? null : o.next],
    ["warn", "Avisar quando faltarem (km)", o.warn == null ? 500 : o.warn],
  ];
  for (const [name, label, val] of fields) {
    const wrap = el("label", label),
      input = el("input");
    input.type = "text";
    input.inputMode = "numeric";
    input.pattern = "[0-9]+|[0-9]{1,3}(\\.[0-9]{3})+";
    input.title = "Use quilômetros inteiros. Exemplo: 141.253";
    input.maxLength = 11;
    input.required = true;
    input.name = name;
    if (val != null) input.value = fmt(Math.floor(val));
    wrap.append(input);
    grid.append(wrap);
  }
  form.append(grid);
  const save = el(
    "button",
    isNew ? "Registrar troca" : "Salvar quilometragens",
    "btn primary",
  );
  save.type = "submit";
  form.append(
    el(
      "p",
      "Use quilômetros inteiros. A porcentagem mostra quanto do intervalo já foi rodado.",
      "muted",
    ),
    save,
  );
  box.append(form);
  form.onsubmit = (e) => {
    e.preventDefault();
    const data = { newChange: isNew };
    fields.forEach(
      ([name]) =>
        (data[name] = Number(
          form.elements.namedItem(name).value.replace(/\./g, ""),
        )),
    );
    if (currentKm !== null && data.current === currentKm) data.current = null;
    action("oil", JSON.stringify(data));
  };
  if (o.id) box.append(button("Histórico de trocas", () => action("history")));
}
function vehicleForm() {
  const box = surface(),
    name = el("input");
  name.maxLength = 42;
  name.value = state.car || "Cerato 2012";
  row(box, "Nome do veículo", name);
  box.append(
    button(
      "Salvar",
      () => {
        pref("car", name.value.trim() || "Cerato 2012");
        openPage("dash");
      },
      true,
    ),
  );
  row(
    box,
    "Manutenção",
    button("Troca de óleo", () => openPage("oil")),
  );
}
function table(box, cols, rows) {
  const t = el("table"),
    head = el("tr");
  cols.forEach((k) => head.append(el("th", k)));
  t.append(head);
  for (const cells of rows) {
    const r = el("tr");
    cells.forEach((v) => r.append(el("td", v)));
    t.append(r);
  }
  box.append(t);
}
function showHistory(h) {
  if (page === "oil") {
    $("content").textContent = "";
    const box = surface();
    box.append(el("h3", "Trocas registradas"));
    table(
      box,
      ["Data do registro", "Km da troca", "Próxima troca"],
      h.changes.map((v) => [date(v[0]), fmt(v[1]), fmt(v[2])]),
    );
    box.append(button("Voltar ao cadastro", () => oilForm(false)));
    return;
  }
  if (page !== "history") return;
  historyData = h;
  renderDays();
}
function renderDays(selected) {
  $("content").textContent = "";
  const box = surface(),
    days = historyData.days;
  if (!days.length) {
    box.append(el("p", "Os trajetos registrados pelo GPS aparecerão aqui."));
    return;
  }
  const months = [...new Set(days.map((d) => d[0].slice(0, 7)))],
    month = selected || months[0],
    select = el("select");
  months.forEach((m) =>
    select.append(new Option(m.slice(5) + "/" + m.slice(0, 4), m)),
  );
  select.value = month;
  select.onchange = () => renderDays(select.value);
  const visible = days.filter((d) => d[0].startsWith(month));
  row(
    box,
    "Total do mês · " +
      fmt(
        visible.reduce((n, d) => n + d[1], 0),
        1,
      ) +
      " km",
    select,
  );
  table(
    box,
    ["Dia", "Distância", "Viagens"],
    visible.map((d) => [date(d[0]), fmt(d[1], 1) + " km", d[2]]),
  );
}
function renderWeather() {
  $("content").textContent = "";
  const box = surface(),
    s = state;
  box.append(
    el("h2", s.temp == null ? "Aguardando temperatura" : s.temp + " °C"),
  );
  const condition = weatherCondition(s.weatherCode, s.weatherDay !== false);
  if (condition) box.append(el("p", condition));
  if (s.temp != null)
    box.append(
      el("p", "Máxima " + s.high + "° · Mínima " + s.low + "°"),
      el(
        "p",
        "Última atualização · " +
          new Date(s.weatherTime).toLocaleString("pt-BR"),
      ),
    );
  else
    box.append(el("p", "A previsão é consultada com sinal de GPS e internet."));
  box.append(el("small", "Dados meteorológicos · Open-Meteo"));
}
function renderMapSetup() {
  const signature = JSON.stringify([
    state.mapRegions,
    state.mapRegion,
    state.offlineMap,
    state.offlineMapError,
  ]);
  if (lastMapSetup === signature) {
    const progress = $("mapOperationProgress");
    if (progress) renderMapProgress(progress, state.offlineMapProgress);
    return;
  }
  lastMapSetup = signature;
  const optionsOpen = $("mapOptions") && $("mapOptions").open;
  $("content").textContent = "";
  const box = surface();
  const busy = state.offlineMap === "downloading";
  const region = el("select");
  region.setAttribute("aria-label", "Região do mapa offline");
  for (const entry of state.mapRegions || []) {
    region.append(
      new Option(
        entry.name + (entry.status === "ready" ? " · baixado" : ""),
        entry.id,
      ),
    );
  }
  if (state.mapRegion) region.value = state.mapRegion.id;
  region.onchange = () => action("mapRegion", region.value);
  region.disabled = busy;
  row(box, "Região do mapa", region);
  if (busy) {
    const progress = createMapProgress();
    progress.id = "mapOperationProgress";
    progress.setAttribute("role", "status");
    renderMapProgress(progress, state.offlineMapProgress);
    box.append(progress);
    return;
  }

  const installed = state.offlineMap === "ready";
  const controls = el("div", null, "map-actions");
  controls.append(
    button(
      installed ? "Atualizar mapa" : "Baixar mapa",
      () => action("downloadLocalMap"),
      true,
    ),
    button("Importar arquivo", () => action("importLocalMap")),
  );
  box.append(controls);
  if (state.offlineMapError) {
    box.append(el("p", state.offlineMapError, "muted"));
  } else if (installed) {
    box.append(el("p", "Mapa disponível offline.", "muted"));
  }

  const options = el("details");
  options.id = "mapOptions";
  options.open = Boolean(optionsOpen);
  options.append(el("summary", "Outras opções"));
  row(
    options,
    "Arquivo já baixado",
    button("Procurar em Downloads", () => action("importFromDownloads")),
  );
  row(
    options,
    "Geofabrik · Arquivo grande",
    button("Baixar e importar Sul", () => action("downloadGeofabrik")),
  );
  row(
    options,
    "Download alternativo",
    button("Baixar no navegador", () => action("viewGeofabrik")),
  );
  row(
    options,
    "Mapa no navegador",
    button("Abrir OpenStreetMap", () => action("viewLocalMapSource")),
  );
  box.append(options);
}
function updateGpsDiagnostics() {
  const gps = state.gpsDiagnostics || {};
  set("gpsStatus", gps.status || "Aguardando dados do Android");
  set("gpsAccuracy", gps.accuracy == null ? "—" : gps.accuracy + " m");
  set(
    "gpsSatellites",
    gps.visible == null ? "Indisponível" : gps.used + " / " + gps.visible,
  );
  set(
    "gpsTime",
    gps.firstFixSeconds != null
      ? gps.firstFixSeconds + " s"
      : gps.elapsedSeconds != null
        ? gps.elapsedSeconds + " s · buscando"
        : "—",
  );
}
function renderSettings() {
  $("content").textContent = "";
  const tabs = el("nav", null, "tabs");
  tabs.setAttribute("aria-label", "Seções das configurações");
  for (const name of [
    "Inicialização",
    "Tema",
    "Navegação",
    "Música",
    "Veículo",
  ]) {
    const b = button(name, () => {
      tab = name;
      renderSettings();
    });
    b.classList.toggle("selected", tab === name);
    tabs.append(b);
  }
  $("content").append(tabs);
  const box = surface();
  function choice(label, key, options) {
    const group = el("div", null, "choices");
    group.setAttribute("role", "group");
    group.setAttribute("aria-label", label);
    options.forEach((option, index) => {
      const chosen = Boolean(state[key]) === Boolean(index);
      const control = button(option, () => pref(key, Boolean(index)));
      control.classList.toggle("selected", chosen);
      control.setAttribute("aria-pressed", String(chosen));
      group.append(control);
    });
    row(box, label, group);
  }
  function permission(label, key, flag) {
    row(
      box,
      label,
      button(flag ? "Autorizado · ajustar" : "Configurar", () =>
        action("permission", key),
      ),
    );
  }
  if (tab === "Inicialização") {
    row(
      box,
      "Atualizações pelo GitHub",
      button("Verificar atualizações", () => action("updates")),
    );

    choice("Movimento", "reducedMotion", ["Padrão", "Reduzido"]);
    choice("Ao abrir o launcher", "autoNav", [
      "Dashboard",
      state.maps ? "Maps com cartões" : "Waze com cartões",
    ]);
    row(
      box,
      "Tela inicial da central",
      button(
        state.homeDefault ? "Cerato ativo" : "Usar como tela inicial",
        () => action("permission", "home"),
      ),
    );
    choice("Registro de viagens pelo GPS", "tracking", ["Desligado", "Ligado"]);
    permission("Localização precisa", "gps", state.gps);
    permission("Avisos de manutenção", "notifications", state.notifications);
  } else if (tab === "Tema") {
    const themes = [
      ["classic", "Spotify à esquerda"],
      ["mirrored", "Spotify à direita"],
      ["gryffindor", "Grifinória"],
      ["horizonte", "Horizonte"],
      ["navigation", "Navegação"],
      ["cinema", "Cinema"],
    ];
    for (const [key, label] of themes) {
      const selected = (state.dashboardTheme || "classic") === key;
      const control = button(selected ? "Selecionado" : "Selecionar", () =>
        action("dashboardTheme", key),
      );
      control.classList.toggle("selected", selected);
      control.setAttribute("aria-label", label);
      control.setAttribute("aria-pressed", String(selected));
      row(box, label, control);
    }
    box.append(button("Ver dashboard", () => openPage("dash")));
  } else if (tab === "Navegação") {
    row(
      box,
      "Sinal e precisão",
      button("Diagnóstico do GPS", () => openPage("gpsDiagnostics")),
    );
    box.append(
      el(
        "p",
        "Radares fixos offline no RS · Pardal e © colaboradores do OpenStreetMap (ODbL).",
        "muted",
      ),
    );
    choice("Aplicativo de GPS", "maps", ["Waze", "Google Maps"]);
    choice("Lado dos cartões no Waze", "wazeOverlayRight", [
      "Esquerda",
      "Direita",
    ]);
    choice("Lado dos cartões no Google Maps", "mapsOverlayRight", [
      "Esquerda",
      "Direita",
    ]);
    row(
      box,
      "Mapa da dashboard",
      button("Regiões e arquivos", () => openPage("mapSetup")),
    );
    row(
      box,
      "Mapas offline",
      button("Como baixar", () => action("offlineMaps")),
    );
    row(
      box,
      "Outros endereços",
      button("Gerenciar endereços", () => openPage("addresses")),
    );
    row(
      box,
      "Destinos favoritos",
      button("Editar endereços", () => openPage("favorites")),
    );
    const range = el("input");
    range.type = "range";
    range.min = 0;
    range.max = 80;
    range.value = state.shade;
    range.ariaLabel = "Intensidade do degradê";
    const preview = el("div", null, "preview");
    preview.style.setProperty("--shade", state.shade / 100);
    const previewOnRight = state.maps
      ? state.mapsOverlayRight !== false
      : state.wazeOverlayRight === true;
    preview.style.setProperty(
      "--shade-angle",
      previewOnRight ? "270deg" : "90deg",
    );
    range.oninput = () =>
      preview.style.setProperty("--shade", range.value / 100);
    range.onchange = () => pref("shade", Number(range.value));
    row(box, "Intensidade do degradê", range);
    row(box, "Prévia sobre o mapa", preview);
    choice("Velocidade na aba recolhida", "tabSpeed", ["Ocultar", "Mostrar"]);
    permission("Exibir sobre o navegador", "overlay", state.overlay);
    permission(
      "Fechar cartões ao sair do mapa (opcional)",
      "usage",
      state.usage,
    );
  } else if (tab === "Música") {
    permission(
      "Sessão de mídia do Spotify · acesso às notificações",
      "media",
      state.mediaAccess,
    );
    row(box, "Alertas do Cerato", el("span", "Silenciosos", "muted"));
    row(
      box,
      "Sons e volume da central",
      button("Abrir ajustes de som", () => action("permission", "sound")),
    );
    row(
      box,
      "Notificações do " + (state.maps ? "Maps" : "Waze"),
      button("Ajustar notificações", () =>
        action("permission", "navigationNotifications"),
      ),
    );
    row(
      box,
      "Spotify na central",
      button("Abrir Spotify", () => action("open", packages.spotify)),
    );
  } else {
    row(
      box,
      "Identificação",
      button(state.car, () => openPage("vehicle")),
    );
    row(
      box,
      "Manutenção",
      button("Troca de óleo", () => openPage("oil")),
    );
    row(
      box,
      "Quilometragem registrada",
      button("Consultar histórico", () => openPage("history")),
    );
  }
}
document.addEventListener("click", (e) => {
  const b = e.target.closest("button");
  if (!b || b.disabled) return;
  const d = b.dataset;
  if (d.page) openPage(d.page);
  else if (d.act) action(d.act);
  else if (d.media) action("media", d.media);
  else if (d.open) action("open", packages[d.open]);
  else if (d.perm) action("permission", d.perm);
});
$("play").onclick = () =>
  state.media.title
    ? action("media", state.media.playing ? "pause" : "play")
    : state.mediaAccess
      ? action("open", packages.spotify)
      : action("permission", "media");
$("back").onclick = backPage;
$("navigationToggle").onclick = () => { navigationCollapsed = !navigationCollapsed; navigationLayout(); window.dispatchEvent(new Event("resize")); };
$("navigationExit").onclick = () => action("dashboardTheme", navigationReturnTheme);
window.addEventListener("resize", cinemaLayout);
openPage("dash");
action("ready");
