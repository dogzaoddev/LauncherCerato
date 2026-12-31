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
  const navigation = document.querySelector(".map-navigation");
  const gpsStatus = document.getElementById("mapGpsStatus");
  const transferBox = createMapProgress();
  transferBox.hidden = true;
  status.after(transferBox);
  const defaultRegion = {
    id: "paranhana",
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
  let lastVisual = null;
  let cachedFix = null;
  let positionUncertain = false;
  let camera = null;
  let headingOrigin = null;
  let movement = null;
  let frameId = 0;
  let reducedMotion = false;
  const defaultMapSpan = 490;
  const drivingSpans = [390, 670, 1100];
  let mapSpan = defaultMapSpan;
  let zoomBand = -1;
  let zoom = null;
  let gryffindor = false;
  let fixedRadars = [];
  let mappedRadars = null;
  let activeRadar = null;
  let passedRadar = null;

  fetch("/assets/pardal/fixed-rs.json")
    .then((response) => (response.ok ? response.json() : []))
    .then((radars) => {
      fixedRadars = radars;
      mappedRadars = null;
    })
    .catch(() => {});

  function project(lat, lon) {
    return {
      x: (lon - area.lon) * metersLon,
      y: (area.lat - lat) * 111320,
    };
  }

  function toFeature(points, style, route) {
    if (points.length < 2) return null;
    const xs = points.map((p) => p.x);
    const ys = points.map((p) => p.y);
    const offsets = [0];
    for (let i = 1; i < points.length; i++) {
      offsets.push(offsets[i - 1] + distance(points[i - 1], points[i]));
    }
    return {
      points,
      offsets,
      route,
      style,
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
                way.tags.ref || way.tags.name,
              );
              if (feature) layers.push(feature);
              points = [];
            }
          });
        });
        if (!layers.some((layer) => layer.style !== 0))
          throw new Error("Mapa sem ruas");
        features = layers.sort((a, b) => a.style - b.style);
        mappedRadars = null;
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
                : fix && !inside
                  ? "Fora da área baixada"
                  : "";
    if (status.textContent !== message) status.textContent = message;
    status.hidden = !message;
    const gpsMessage = fix
      ? (positionUncertain ? "GPS ao vivo · rua incerta" : "GPS ao vivo")
      : withinArea(cachedFix) ? "Última posição · buscando satélites" : "GPS desconectado";
    if (gpsStatus.textContent !== gpsMessage)
      gpsStatus.textContent = gpsMessage;
    gpsStatus.classList.toggle("connected", Boolean(fix));
    credit.hidden = !ready;
    download.hidden = phase === "ready" && !loadFailed;
    navigation.hidden = phase === "downloading";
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

  function matchingRoad(point, radius, bearing, previous = null) {
    if (!features) return point;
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
        // Prefer a continuing road only by a bounded amount; nearby parallel roads
        // still win clearly better GPS/heading matches.
        const continuity = previous && previous.way === way ? Math.min(5, radius / 4) : 0;
        const score = separation + difference / 7 - continuity;
        if (score < bestScore) {
          best = {
            ...candidate,
            way,
            along,
            offset: way.offsets[i - 1] + t * Math.sqrt(length2),
          };
          bestScore = score;
        }
      }
    }
    return best;
  }

  function radarDistance(vehicle, radar) {
    if (
      radar.direction != null &&
      Math.abs(angleDelta(vehicle.angle, radar.direction)) > 60
    )
      return Infinity;
    const forward = Math.abs(angleDelta(vehicle.angle, vehicle.along)) <= 90;
    if (vehicle.way === radar.way)
      return (radar.offset - vehicle.offset) * (forward ? 1 : -1);
    if (!vehicle.way.route || vehicle.way.route !== radar.way.route)
      return Infinity;
    const from = vehicle.way.points;
    const to = radar.way.points;
    const end = forward ? from[from.length - 1] : from[0];
    const remaining = forward
      ? vehicle.way.offsets[from.length - 1] - vehicle.offset
      : vehicle.offset;
    if (distance(end, to[0]) < 0.5) return remaining + radar.offset;
    if (distance(end, to[to.length - 1]) < 0.5)
      return remaining + radar.way.offsets[to.length - 1] - radar.offset;
    return Infinity;
  }

  function radarAlert() {
    if (
      !features ||
      !withinArea(fix) ||
      !(fix.accuracy <= 25) ||
      !lastFix ||
      !lastFix.way ||
      lastFix.angle == null
    ) {
      activeRadar = null;
      return null;
    }
    if (!mappedRadars) {
      mappedRadars = fixedRadars
        .filter(withinArea)
        .map((entry) => ({
          ...entry,
          ...matchingRoad(project(entry.lat, entry.lon), 24, entry.direction),
        }))
        .filter((entry) => entry.way);
    }

    if (passedRadar && distance(lastFix, passedRadar) > 100) passedRadar = null;
    if (activeRadar) {
      const meters = radarDistance(lastFix, activeRadar);
      if (meters >= -18 && meters <= 450)
        return { limit: activeRadar.limit, distance: meters };
      if (
        meters < -18 ||
        (meters === Infinity && distance(lastFix, activeRadar) < 42)
      )
        passedRadar = activeRadar;
      activeRadar = null;
    }
    if (!(fix.speed >= 2)) return null;

    let nearest = 401;
    for (const candidate of mappedRadars) {
      if (passedRadar && distance(passedRadar, candidate) < 40) continue;
      const meters = radarDistance(lastFix, candidate);
      if (meters >= 0 && meters < nearest) {
        activeRadar = candidate;
        nearest = meters;
      }
    }
    return activeRadar ? { limit: activeRadar.limit, distance: nearest } : null;
  }

  function atOffset(way, offset) {
    offset = Math.max(0, Math.min(way.offsets[way.offsets.length - 1], offset));
    // A segment lookup keeps animation on the roadway, including its bends.
    let lo = 1, hi = way.offsets.length - 1;
    while (lo < hi) {
      const mid = (lo + hi) >>> 1;
      if (way.offsets[mid] < offset) lo = mid + 1; else hi = mid;
    }
    const i = lo, a = way.points[i - 1], b = way.points[i];
    const length = way.offsets[i] - way.offsets[i - 1];
    const t = length > 0 ? (offset - way.offsets[i - 1]) / length : 0;
    return { x: mix(a.x, b.x, t), y: mix(a.y, b.y, t), way, offset };
  }

  function roadPath(from, to) {
    if (!from || !from.way || !to.way) return null;
    if (from.way === to.way) return [
      { way: to.way, start: from.offset, end: to.offset }
    ];
    const a = from.way, b = to.way;
    let best = null, bestLength = Infinity;
    for (const i of [0, a.points.length - 1])
      for (const j of [0, b.points.length - 1]) {
        if (distance(a.points[i], b.points[j]) > 0.75) continue;
        const length = Math.abs(a.offsets[i] - from.offset) + Math.abs(to.offset - b.offsets[j]);
        if (length < bestLength) {
          bestLength = length;
          best = [
            { way: a, start: from.offset, end: a.offsets[i] },
            { way: b, start: b.offsets[j], end: to.offset },
          ];
        }
      }
    // Do not fly across disconnected geometry or animate a large detour.
    return bestLength <= Math.max(30, distance(from, to) * 3 + 20) ? best : null;
  }

  function positionOnPath(path, progress) {
    let remaining = path.reduce((sum, leg) => sum + Math.abs(leg.end - leg.start), 0) * progress;
    for (const leg of path) {
      const length = Math.abs(leg.end - leg.start);
      if (remaining <= length) return atOffset(leg.way, mix(leg.start, leg.end, length ? remaining / length : 1));
      remaining -= length;
    }
    const last = path[path.length - 1];
    return atOffset(last.way, last.end);
  }

  function updatePosition(point) {
    if (!withinArea(point)) {
      camera = null;
      lastFix = null;
      lastVisual = null;
      positionUncertain = false;
      headingOrigin = null;
      movement = null;
      if (!point && withinArea(cachedFix)) {
        const cached = matchingRoad(project(cachedFix.lat, cachedFix.lon), 25, null);
        camera = { ...cached, angle: 0 };
      }
      return;
    }
    if (lastFix && lastFix.fix >= point.fix) return;
    const raw = project(point.lat, point.lon);
    const interval = lastFix ? point.fix - lastFix.fix : 0;
    const jump = !lastFix || interval > 5000 || distance(raw, lastFix) > 350;
    const stopped = point.speed != null && point.speed < 0.8;
    const accuracy = point.accuracy || 0;
    if (jump || stopped) headingOrigin = raw;
    let angle = lastFix ? lastFix.angle : null;
    if (
      !stopped &&
      Number.isFinite(point.bearing) &&
      (point.speed == null || point.speed >= 2)
    ) {
      angle = point.bearing;
      headingOrigin = raw;
    } else if (
      !stopped &&
      distance(raw, headingOrigin) >= Math.max(4, accuracy / 2)
    ) {
      angle =
        (Math.atan2(raw.x - headingOrigin.x, headingOrigin.y - raw.y) * 180) /
        Math.PI;
      headingOrigin = raw;
    }
    // Keep the pre-existing stricter road match for radar alerts.
    const radarPosition = matchingRoad(raw, Math.max(7, Math.min(accuracy + 3, 20)), angle);
    const visual = matchingRoad(raw, Math.max(9, Math.min(accuracy + 5, 28)),
      stopped ? null : angle, jump ? null : lastVisual);
    if (stopped && camera && !jump && lastFix && distance(raw, lastFix) < 12 &&
        lastVisual && lastVisual.way && visual.way) {
      lastFix = { ...lastFix, fix: point.fix };
      return;
    }
    lastFix = { ...radarPosition, angle, fix: point.fix };
    positionUncertain = !visual.way || accuracy > 40;
    if (positionUncertain) {
      lastVisual = null;
      movement = null;
      if (!camera || jump) camera = { ...raw, angle: angle ?? 0 };
      return;
    }
    const next = { ...visual, angle: angle ?? 0, fix: point.fix };
    const path = !jump && roadPath(camera, next);
    if (reducedMotion || !path) {
      camera = next;
      movement = null;
    } else {
      movement = {
        start: performance.now(),
        duration: Math.max(450, Math.min(1450, interval + 100)),
        from: camera,
        to: next,
        path,
      };
    }
    lastVisual = next;
  }

  function updateZoom(point) {
    if (!withinArea(point) || !Number.isFinite(point.speed) || point.speed < 0)
      return;
    const kmh = point.speed * 3.6;
    // Separate entry and exit speeds keep GPS jitter from switching bands.
    const band =
      kmh >= 82 || (zoomBand === 2 && kmh >= 72)
        ? 2
        : kmh >= 45 || (zoomBand >= 1 && kmh >= 36)
          ? 1
          : 0;
    if (band === zoomBand) return;
    zoomBand = band;
    const target = drivingSpans[band];
    if (reducedMotion) {
      mapSpan = target;
      zoom = null;
    } else {
      zoom = { start: performance.now(), from: mapSpan, to: target };
    }
  }

  function mix(a, b, progress) {
    return a + (b - a) * progress;
  }

  function requestDraw() {
    if (!frameId) frameId = window.requestAnimationFrame(draw);
  }

  function drawBroom(time) {
    ctx.rotate(Math.PI / 10);
    const pulse = reducedMotion ? 0 : time / 320;
    for (let i = 0; i < 7; i++) {
      ctx.globalAlpha = 0.22 + 0.5 * Math.pow(Math.sin(pulse + i), 2);
      ctx.fillStyle = "#ffc35e";
      ctx.beginPath();
      ctx.arc(
        Math.sin(i * 2.2) * (2 + i),
        12 + i * 2.9,
        i % 3 === 0 ? 1.35 : 0.75,
        0,
        Math.PI * 2,
      );
      ctx.fill();
    }
    ctx.globalAlpha = 1;
    ctx.lineCap = "round";
    ctx.strokeStyle = "#bd773f";
    ctx.lineWidth = 3.4;
    ctx.beginPath();
    ctx.moveTo(0, -16);
    ctx.lineTo(0, 8);
    ctx.stroke();
    ctx.strokeStyle = "#f4c180";
    ctx.lineWidth = 1.1;
    ctx.beginPath();
    ctx.moveTo(-0.65, -15);
    ctx.lineTo(-0.65, 8);
    ctx.stroke();
    ctx.fillStyle = "#bc762d";
    ctx.beginPath();
    ctx.moveTo(-2.4, 3);
    ctx.quadraticCurveTo(-5, 9, -7, 16);
    ctx.quadraticCurveTo(0, 14, 6, 17);
    ctx.quadraticCurveTo(4, 7, 2.4, 3);
    ctx.closePath();
    ctx.fill();
    ctx.strokeStyle = "#ffd082";
    for (let strand = -3; strand <= 3; strand++) {
      ctx.beginPath();
      ctx.moveTo(strand / 2, 4);
      ctx.quadraticCurveTo(strand / 2, 8, strand * 1.65, 15);
      ctx.stroke();
    }
    ctx.fillStyle = "#fae2a1";
    ctx.fillRect(-3, 3, 6, 2.4);
  }

  function draw(time) {
    frameId = 0;
    const w = canvas.clientWidth;
    const h = canvas.clientHeight;
    if (!w || !h || document.hidden) return;
    if (movement) {
      const { start, duration, from, to } = movement;
      const progress = Math.max(0, Math.min(1, (time - start) / duration));
      camera = {
        ...positionOnPath(movement.path, progress),
        angle: from.angle + angleDelta(from.angle, to.angle) * progress,
      };
      if (progress >= 1) movement = null;
      else requestDraw();
    }
    if (zoom) {
      const progress = Math.max(0, Math.min(1, (time - zoom.start) / 1100));
      const eased = progress * progress * (3 - 2 * progress);
      mapSpan = mix(zoom.from, zoom.to, eased);
      if (progress >= 1) zoom = null;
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
    const navigation = document.body.classList.contains("navigation-dash");
    const mapOnly = document.body.classList.contains("navigation-map-only") || document.body.classList.contains("navigation-collapsed");
    const right = document.body.classList.contains("navigation-right");
    const land = ctx.createLinearGradient(0, h, w, 0);
    land.addColorStop(0, navigation ? "#263d35" : "#182521");
    land.addColorStop(1, navigation ? "#3c6253" : "#29403a");
    ctx.fillStyle = land;
    ctx.fillRect(0, 0, w, h);
    if (!features) return;
    const scale = h / mapSpan;
    const panorama = document.body.classList.contains("horizonte");
    const anchorX = w * (navigation ? (mapOnly ? 0.5 : right ? 0.34 : 0.66) : panorama ? 0.5 : 0.69);
    const anchorY = h * (navigation ? 0.53 : panorama ? 0.46 : 0.53);
    const {
      x: cameraX,
      y: cameraY,
      angle,
    } = camera || { x: 0, y: 0, angle: 0 };
    const heading = (angle * Math.PI) / 180;
    const cos = Math.cos(heading);
    const sin = Math.sin(heading);
    // Bound the rotated view in map coordinates for road culling.
    const centerX =
      cameraX + ((w / 2 - anchorX) * cos - (h / 2 - anchorY) * sin) / scale;
    const centerY =
      cameraY + ((w / 2 - anchorX) * sin + (h / 2 - anchorY) * cos) / scale;
    const radiusX =
      ((Math.abs(cos) * w) / 2 + (Math.abs(sin) * h) / 2 + 4) / scale;
    const radiusY =
      ((Math.abs(sin) * w) / 2 + (Math.abs(cos) * h) / 2 + 4) / scale;
    ctx.save();
    ctx.translate(anchorX, anchorY);
    ctx.rotate(-heading);
    const colors = navigation ? ["#4f97ac", "#90a099", "#e8c58c"] : ["#438392", "#62736a", "#c49f6d"];
    const widths = [5.5, 1.6, 3.35];
    ctx.lineJoin = "round";
    ctx.lineCap = "round";
    features.forEach((way) => {
      if (
        way.maxX < centerX - radiusX ||
        way.minX > centerX + radiusX ||
        way.maxY < centerY - radiusY ||
        way.minY > centerY + radiusY
      )
        return;
      ctx.beginPath();
      way.points.forEach((point, i) => {
        const x = (point.x - cameraX) * scale,
          y = (point.y - cameraY) * scale;
        if (i) ctx.lineTo(x, y);
        else ctx.moveTo(x, y);
      });
      ctx.strokeStyle = colors[way.style];
      ctx.lineWidth = widths[way.style];
      ctx.stroke();
    });
    ctx.restore();
    if (!camera || positionUncertain) return;
    ctx.save();
    if (!fix) ctx.globalAlpha = 0.5;
    ctx.translate(anchorX, anchorY);
    ctx.beginPath();
    ctx.arc(0, 0, gryffindor ? 18 : 13, 0, 2 * Math.PI);
    ctx.fillStyle = gryffindor ? "rgba(148,49,49,.45)" : "rgba(255,119,82,.30)";
    ctx.fill();
    if (gryffindor) {
      drawBroom(time);
      ctx.restore();
      return;
    }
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
    gryffindor = state.dashboardTheme === "gryffindor";
    const nextArea = state.mapRegion || defaultRegion;
    const key = nextArea.id + ":" + (state.offlineMapRevision || 0);
    const newPhase = state.offlineMap || "missing";
    if (key !== mapKey || (newPhase === "ready" && phase !== "ready")) {
      mapKey = key;
      area = nextArea;
      metersLon = 111320 * Math.cos((area.lat * Math.PI) / 180);
      features = null;
      mappedRadars = null;
      activeRadar = null;
      passedRadar = null;
      camera = null;
      lastFix = null;
      lastVisual = null;
      cachedFix = null;
      positionUncertain = false;
      headingOrigin = null;
      movement = null;
      loadFailed = false;
      mapSpan = defaultMapSpan;
      zoomBand = -1;
      zoom = null;
      if (newPhase === "ready") loadMap();
    }
    phase = newPhase;
    transferBox.hidden = phase !== "downloading";
    if (!transferBox.hidden)
      renderMapProgress(transferBox, state.offlineMapProgress);
    reducedMotion =
      Boolean(state.reducedMotion || state.systemReducedMotion) ||
      window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    if (reducedMotion && movement) {
      camera = movement.to;
      movement = null;
    }
    if (reducedMotion && zoom) {
      mapSpan = zoom.to;
      zoom = null;
    }
    fix = state.mapPosition || null;
    cachedFix = state.cachedMapPosition || null;
    gpsSetup.hidden = phase !== "ready" || state.gps || loadFailed;
    if (features) {
      if (fix || cachedFix || camera) updatePosition(fix);
      updateZoom(fix);
    }
    updateStatus();
    requestDraw();
    return radarAlert();
  };
})();
