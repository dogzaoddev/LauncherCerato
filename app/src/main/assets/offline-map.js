"use strict";

function createMapProgress() {
  const box = document.createElement("span");
  box.className = "map-transfer";
  for (const tag of ["span", "progress", "small"])
    box.append(document.createElement(tag));
  box.children[1].max = 100;
  box.children[1].setAttribute("aria-label", "Progresso do mapa");
  return box;
}

function renderMapProgress(box, transfer) {
  const { stage, bytes, total, seconds, stageSeconds } = transfer || {};
  const [label, bar, detail] = box.children;
  const knownSize = total > 0;
  const percent = knownSize
    ? Math.min(100, Math.floor((bytes / total) * 100))
    : null;
  const title =
    (stage || "Iniciando…") + (knownSize ? " · " + percent + "%" : "");
  if (label.textContent !== title) label.textContent = title;
  if (knownSize) {
    if (!bar.hasAttribute("value") || bar.value !== percent)
      bar.value = percent;
  } else {
    bar.removeAttribute("value");
  }
  const formatBytes = (value) =>
    value >= 1048576
      ? (value / 1048576).toLocaleString("pt-BR", {
          maximumFractionDigits: 1,
        }) + " MB"
      : (value / 1024).toLocaleString("pt-BR", { maximumFractionDigits: 1 }) +
        " KB";
  const formatTime = (value) =>
    value < 60
      ? value + " s"
      : Math.floor(value / 60) + " min " + (value % 60) + " s";

  const info = [];
  if (bytes > 0 || knownSize) {
    info.push(
      formatBytes(bytes) + (knownSize ? " de " + formatBytes(total) : ""),
    );
    const timeLeft = (stageSeconds * (total - bytes)) / bytes;
    if (
      knownSize &&
      bytes > 0 &&
      bytes < total &&
      stageSeconds >= 5 &&
      timeLeft >= 1
    )
      info.push("≈ " + formatTime(Math.ceil(timeLeft)) + " restantes");
  }
  if (seconds >= 0) info.push(formatTime(seconds) + " decorridos");
  const message = info.join(" · ");
  if (detail.textContent !== message) detail.textContent = message;
}

const updateLocalMap = (() => {
  const canvas = document.getElementById("localMapCanvas");
  const ctx = canvas.getContext("2d");
  const status = document.getElementById("mapStatus");
  const download = document.getElementById("downloadLocalMap");
  const gpsSetup = document.getElementById("mapGpsSetup");
  const credit = document.getElementById("mapCredit");
  const nav = document.getElementById("navLabel");
  const transferBox = createMapProgress();
  transferBox.hidden = true;
  status.after(transferBox);
  const defaultRegion = {
    id: "paranhana",
    name: "Vale do Paranhana",
    lat: -29.518,
    lon: -50.778,
    south: -29.675,
    west: -50.885,
    north: -29.465,
    east: -50.715,
  };
  let area = defaultRegion;
  let mapKey = null;
  let metersLon = 111320 * Math.cos((area.lat * Math.PI) / 180);
  const majorRoad = /^(motorway|trunk|primary|secondary|tertiary)(_|$)/;
  let features = null;
  let phase = "";
  let loadFailed = false;
  let fix = null;
  let lastFix = null;
  let marker = null;
  let camera = { x: 0, y: 0 };
  let movement = null;
  let frameId = 0;
  let reducedMotion = false;

  function project(lat, lon) {
    return {
      x: (lon - area.lon) * metersLon,
      y: (area.lat - lat) * 111320,
    };
  }

  function toFeature(points, style, name) {
    if (points.length < 2) return null;
    const xs = points.map((p) => p.x);
    const ys = points.map((p) => p.y);
    return {
      points,
      style,
      name,
      minX: Math.min.apply(null, xs),
      minY: Math.min.apply(null, ys),
      maxX: Math.max.apply(null, xs),
      maxY: Math.max.apply(null, ys),
    };
  }

  function loadMap() {
    loadFailed = false;
    const requested = mapKey;
    fetch(
      "/offline-map/" + area.id + ".json?v=" + encodeURIComponent(requested),
      { cache: "no-store" },
    )
      .then((response) => {
        if (!response.ok) throw new Error("Mapa indisponível");
        return response.json();
      })
      .then((data) => {
        if (requested !== mapKey) return;
        const layers = [];
        data.elements.forEach((way) => {
          if (!way.tags || !Array.isArray(way.geometry)) return;
          const style = way.tags.waterway
            ? 0
            : majorRoad.test(way.tags.highway || "")
              ? 2
              : 1;
          let points = [];
          // Overpass inserts null where geometry extends beyond the downloaded area.
          way.geometry.concat(null).forEach((point) => {
            if (
              point &&
              Number.isFinite(point.lat) &&
              Number.isFinite(point.lon)
            )
              points.push(project(point.lat, point.lon));
            else {
              const feature = toFeature(
                points,
                style,
                way.tags.name || way.tags.ref || "",
              );
              if (feature) layers.push(feature);
              points = [];
            }
          });
        });
        if (!layers.some((layer) => layer.style !== 0))
          throw new Error("Mapa sem ruas");
        features = layers.sort((a, b) => a.style - b.style);
        updateStatus();
        requestDraw();
      })
      .catch(() => {
        if (requested !== mapKey) return;
        loadFailed = true;
        updateStatus();
      });
  }

  function withinArea(point) {
    return (
      point &&
      point.lat >= area.south &&
      point.lat <= area.north &&
      point.lon >= area.west &&
      point.lon <= area.east
    );
  }

  function updateStatus() {
    const ready = Boolean(features);
    const inside = withinArea(fix);
    const message =
      phase === "ready" && loadFailed
        ? "Mapa indisponível"
        : phase === "error"
          ? "Falha no download"
          : phase === "downloading"
            ? "Preparando mapa"
            : phase === "ready" && !ready
              ? "Carregando mapa…"
              : !ready
                ? "Mapa offline"
                : !fix
                  ? "Aguardando GPS"
                  : !inside
                    ? "Fora da área baixada"
                    : "GPS ao vivo";
    if (status.textContent !== message) status.textContent = message;
    credit.hidden = !ready;
    download.hidden = phase === "ready" && !loadFailed;
    nav.hidden = phase === "downloading";
    download.textContent =
      phase === "downloading"
        ? "Ver progresso"
        : phase === "error" || loadFailed
          ? "Tentar novamente"
          : "Configurar mapa";
  }

  function distance(a, b) {
    return Math.hypot(b.x - a.x, b.y - a.y);
  }

  function angleDelta(a, b) {
    return ((((b - a + 180) % 360) + 360) % 360) - 180;
  }

  function matchingRoad(point, accuracy, bearing) {
    if (!features) return point;
    const radius = Math.max(7, Math.min(accuracy + 3, 20));
    let best = point;
    let bestScore = Infinity;
    for (const way of features) {
      if (
        way.style === 0 ||
        point.x < way.minX - radius ||
        point.x > way.maxX + radius ||
        point.y < way.minY - radius ||
        point.y > way.maxY + radius
      )
        continue;
      for (let i = 1; i < way.points.length; i++) {
        const a = way.points[i - 1];
        const b = way.points[i];
        const dx = b.x - a.x;
        const dy = b.y - a.y;
        const length2 = dx * dx + dy * dy;
        if (!length2) continue;
        const t = Math.max(
          0,
          Math.min(1, ((point.x - a.x) * dx + (point.y - a.y) * dy) / length2),
        );
        const candidate = { x: a.x + t * dx, y: a.y + t * dy };
        const separation = distance(point, candidate);
        if (separation > radius) continue;
        const along = (Math.atan2(dx, -dy) * 180) / Math.PI + 360;
        const difference =
          bearing == null
            ? 0
            : Math.min(
                Math.abs(angleDelta(bearing, along)),
                Math.abs(angleDelta(bearing, along + 180)),
              );
        if (difference > 55) continue;
        const score = separation + difference / 7;
        if (score < bestScore) {
          best = Object.assign(candidate, { street: way.name });
          bestScore = score;
        }
      }
    }
    return best;
  }

  function updatePosition(point) {
    if (!withinArea(point)) {
      marker = null;
      lastFix = null;
      movement = null;
      camera = { x: 0, y: 0 };
      requestDraw();
      return;
    }
    if (lastFix && lastFix.fix === point.fix) return;
    const raw = project(point.lat, point.lon);
    const bearing =
      point.speed == null || point.speed > 2 ? point.bearing : null;
    const next = matchingRoad(raw, point.accuracy || 0, bearing);
    const step = lastFix && distance(next, lastFix);
    if (
      marker &&
      point.speed != null &&
      point.speed < 0.8 &&
      distance(marker, next) < 12
    ) {
      lastFix = Object.assign(next, { fix: point.fix });
      return;
    }
    next.angle = bearing != null ? bearing : marker ? marker.angle : 0;
    if (bearing == null && step > 3) {
      next.angle =
        (Math.atan2(next.x - lastFix.x, lastFix.y - next.y) * 180) / Math.PI;
    }
    const jump =
      !marker ||
      !lastFix ||
      point.fix - lastFix.fix > 4500 ||
      distance(marker, next) > 140;
    const follow = jump || distance(next, camera) > 115;
    const nextCamera = follow ? { x: next.x, y: next.y } : camera;
    if (reducedMotion || jump) {
      marker = next;
      camera = nextCamera;
      movement = null;
    } else {
      movement = {
        start: performance.now(),
        from: marker,
        to: next,
        fromCamera: camera,
        toCamera: nextCamera,
      };
    }
    lastFix = Object.assign({}, next, { fix: point.fix });
    requestDraw();
  }

  function mix(a, b, progress) {
    return a + (b - a) * progress;
  }

  function requestDraw() {
    if (!frameId) frameId = window.requestAnimationFrame(draw);
  }

  function draw(time) {
    frameId = 0;
    const w = canvas.clientWidth;
    const h = canvas.clientHeight;
    if (!w || !h || document.hidden) return;
    if (movement) {
      const progress = Math.max(0, Math.min(1, (time - movement.start) / 650));
      marker = {
        x: mix(movement.from.x, movement.to.x, progress),
        y: mix(movement.from.y, movement.to.y, progress),
        angle:
          movement.from.angle +
          angleDelta(movement.from.angle, movement.to.angle) * progress,
      };
      camera = {
        x: mix(movement.fromCamera.x, movement.toCamera.x, progress),
        y: mix(movement.fromCamera.y, movement.toCamera.y, progress),
      };
      if (progress >= 1) movement = null;
      else requestDraw();
    }
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const pixelWidth = Math.round(w * dpr);
    const pixelHeight = Math.round(h * dpr);
    if (canvas.width !== pixelWidth || canvas.height !== pixelHeight) {
      canvas.width = pixelWidth;
      canvas.height = pixelHeight;
    }
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    const land = ctx.createLinearGradient(0, h, w, 0);
    land.addColorStop(0, "#182521");
    land.addColorStop(1, "#29403a");
    ctx.fillStyle = land;
    ctx.fillRect(0, 0, w, h);
    if (!features) return;
    const scale = h / 490;
    const offsetX = w * 0.69 - camera.x * scale;
    const offsetY = h * 0.53 - camera.y * scale;
    const left = -offsetX / scale,
      right = (w - offsetX) / scale;
    const top = -offsetY / scale,
      bottom = (h - offsetY) / scale;
    const colors = ["#438392", "#62736a", "#c49f6d"];
    const widths = [5.5, 1.6, 3.35];
    ctx.lineJoin = "round";
    ctx.lineCap = "round";
    features.forEach((way) => {
      if (
        way.maxX < left ||
        way.minX > right ||
        way.maxY < top ||
        way.minY > bottom
      )
        return;
      ctx.beginPath();
      way.points.forEach((point, i) => {
        const x = point.x * scale + offsetX,
          y = point.y * scale + offsetY;
        if (i) ctx.lineTo(x, y);
        else ctx.moveTo(x, y);
      });
      ctx.strokeStyle = colors[way.style];
      ctx.lineWidth = widths[way.style];
      ctx.stroke();
    });
    if (!marker) return;
    ctx.save();
    ctx.translate(marker.x * scale + offsetX, marker.y * scale + offsetY);
    ctx.beginPath();
    ctx.arc(0, 0, 13, 0, 2 * Math.PI);
    ctx.fillStyle = "rgba(255,119,82,.30)";
    ctx.fill();
    ctx.rotate((marker.angle * Math.PI) / 180);
    ctx.beginPath();
    ctx.moveTo(0, -9);
    ctx.lineTo(6, 6);
    ctx.lineTo(0, 3);
    ctx.lineTo(-6, 6);
    ctx.closePath();
    ctx.fillStyle = "#fff3de";
    ctx.strokeStyle = "#c8374a";
    ctx.lineWidth = 1.6;
    ctx.fill();
    ctx.stroke();
    ctx.restore();
  }

  window.addEventListener("resize", requestDraw);
  document.addEventListener("visibilitychange", requestDraw);

  return (state) => {
    const nextArea = state.mapRegion || defaultRegion;
    const key = nextArea.id + ":" + (state.offlineMapRevision || 0);
    const newPhase = state.offlineMap || "missing";
    if (key !== mapKey || (newPhase === "ready" && phase !== "ready")) {
      mapKey = key;
      area = nextArea;
      metersLon = 111320 * Math.cos((area.lat * Math.PI) / 180);
      features = null;
      marker = null;
      lastFix = null;
      movement = null;
      loadFailed = false;
      camera = { x: 0, y: 0 };
      if (newPhase === "ready") loadMap();
    }
    phase = newPhase;
    transferBox.hidden = phase !== "downloading";
    if (!transferBox.hidden)
      renderMapProgress(transferBox, state.offlineMapProgress);
    const regionLabel = document.getElementById("localMapRegion");
    if (regionLabel.textContent !== area.name)
      regionLabel.textContent = area.name;
    reducedMotion =
      Boolean(state.reducedMotion || state.systemReducedMotion) ||
      window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    if (reducedMotion && movement) {
      marker = movement.to;
      camera = movement.toCamera;
      movement = null;
    }
    fix = state.mapPosition || null;
    gpsSetup.hidden = phase !== "ready" || state.gps || loadFailed;
    const street = document.getElementById("localMapStreet");
    const name =
      features && withinArea(fix) && lastFix ? lastFix.street || "" : "";
    if (street.textContent !== name) street.textContent = name;
    street.hidden = !name;
    updateStatus();
    if (features && (fix || marker)) updatePosition(fix);
    requestDraw();
  };
})();
