function calcSleepMusic(minute) {
  const fadeEnd = 35;
  if (minute <= 0) return 1;
  if (minute >= fadeEnd) return 0;
  return Math.exp(-4.0 * (minute / fadeEnd));
}

function calcSleepLight(minute) {
  const fadeEnd = 45;
  if (minute <= 0) return 1;
  if (minute >= fadeEnd) return 0;
  return Math.pow(1 - minute / fadeEnd, 3);
}

function calcSleepColorTemp(minute) {
  if (minute <= 0) return 5000;
  if (minute >= 45) return 2000;
  return 5000 + (2000 - 5000) * (minute / 45);
}

function kelvinToRGB(K) {
  const t = K / 100;
  let r, g, b;
  if (t <= 66) {
    r = 255;
    g = 99.4708025861 * Math.log(t) - 161.1195681661;
    b = t <= 19 ? 0 : 138.5177312231 * Math.log(t - 10) - 305.0447927307;
  } else {
    r = 329.698727446 * Math.pow(t - 60, -0.1332047592);
    g = 288.1221695283 * Math.pow(t - 60, -0.0755148492);
    b = 255;
  }
  return `rgb(${Math.round(Math.max(0, Math.min(255, r)))},${Math.round(Math.max(0, Math.min(255, g)))},${Math.round(Math.max(0, Math.min(255, b)))})`;
}

function generatePoints(calcFn, startMin, endMin, steps = 200) {
  const points = [];
  for (let i = 0; i <= steps; i++) {
    const minute = startMin + (i / steps) * (endMin - startMin);
    points.push({ x: minute, y: calcFn(minute) });
  }
  return points;
}

function pathFromPoints(points, W, H, duration, padX, padY) {
  const chartW = W - padX * 2;
  const chartH = H - padY * 2;
  return points
    .map((p, i) => {
      const x = padX + (p.x / duration) * chartW;
      const y = padY + (1 - p.y) * chartH;
      return `${i === 0 ? "M" : "L"}${x.toFixed(2)},${y.toFixed(2)}`;
    })
    .join(" ");
}

function areaFromPoints(points, W, H, duration, padX, padY) {
  const chartW = W - padX * 2;
  const chartH = H - padY * 2;
  const baseline = padY + chartH;
  let d = `M${(padX + (points[0].x / duration) * chartW).toFixed(2)},${baseline} `;
  points.forEach((p) => {
    const x = padX + (p.x / duration) * chartW;
    const y = padY + (1 - p.y) * chartH;
    d += `L${x.toFixed(2)},${y.toFixed(2)} `;
  });
  const lastX = padX + (points[points.length - 1].x / duration) * chartW;
  d += `L${lastX.toFixed(2)},${baseline} Z`;
  return d;
}

export default function DuskCurveGraph() {
  const duration = 50;
  const W = 720;
  const H = 280;
  const padX = 56;
  const padY = 28;
  const chartW = W - padX * 2;
  const chartH = H - padY * 2;

  const lightPoints = generatePoints(calcSleepLight, 0, duration);
  const musicPoints = generatePoints(calcSleepMusic, 0, duration);

  const lightPath = pathFromPoints(lightPoints, W, H, duration, padX, padY);
  const musicPath = pathFromPoints(musicPoints, W, H, duration, padX, padY);
  const lightArea = areaFromPoints(lightPoints, W, H, duration, padX, padY);
  const musicArea = areaFromPoints(musicPoints, W, H, duration, padX, padY);

  const gradStops = [];
  for (let i = 0; i <= 10; i++) {
    const t = i / 10;
    const minute = t * duration;
    const K = calcSleepColorTemp(minute);
    const intensity = calcSleepLight(minute);
    gradStops.push({ offset: `${(t * 100).toFixed(0)}%`, color: kelvinToRGB(K), opacity: 0.15 + intensity * 0.35 });
  }

  const ctStops = [];
  for (let i = 0; i <= 20; i++) {
    const t = i / 20;
    ctStops.push({ offset: `${(t * 100).toFixed(0)}%`, color: kelvinToRGB(calcSleepColorTemp(t * duration)) });
  }

  const timeLabels = [
    { minute: 0, label: "T", bold: true },
    { minute: 10, label: "+10" },
    { minute: 20, label: "+20" },
    { minute: 30, label: "+30" },
    { minute: 35, label: "+35" },
    { minute: 45, label: "+45" },
  ];

  const yLabels = [
    { value: 0, label: "0%" },
    { value: 0.25, label: "25%" },
    { value: 0.5, label: "50%" },
    { value: 0.75, label: "75%" },
    { value: 1, label: "100%" },
  ];

  const annotations = [
    { time: "T", desc: "Bedtime \u00B7 music at current volume" },
    { time: "+10", desc: "Music noticeably quieter" },
    { time: "+20", desc: "Music very faint" },
    { time: "+35", desc: "Music silent \u00B7 playback stops" },
  ];

  return (
    <div style={{ background: 'rgba(0,0,0,0.85)', borderRadius: 12, padding: '16px 8px 12px', marginTop: 8 }}>
      <div style={{ display: 'flex', gap: 16, justifyContent: 'center', padding: '4px 0 8px', flexWrap: 'wrap' }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
          <div style={{ width: 20, height: 2.5, borderRadius: 2, background: kelvinToRGB(3400) }} />
          <span style={{ fontSize: 9, color: 'rgba(255,255,255,0.45)', fontFamily: 'monospace', letterSpacing: '0.04em' }}>HUE LIGHTING</span>
        </div>
        <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
          <div style={{ width: 20, height: 2.5, borderRadius: 2, background: '#6C9CFC' }} />
          <span style={{ fontSize: 9, color: 'rgba(255,255,255,0.45)', fontFamily: 'monospace', letterSpacing: '0.04em' }}>MUSIC VOLUME</span>
        </div>
      </div>

      <svg viewBox={`0 0 ${W} ${H}`} style={{ width: '100%', height: 'auto' }}>
        <defs>
          <linearGradient id="lightGrad-sleep" x1="0%" y1="0%" x2="100%" y2="0%">
            {gradStops.map((s, i) => (
              <stop key={i} offset={s.offset} stopColor={s.color} stopOpacity={s.opacity} />
            ))}
          </linearGradient>
          <linearGradient id="musicGrad-sleep" x1="0%" y1="0%" x2="100%" y2="0%">
            <stop offset="0%" stopColor="#6C9CFC" stopOpacity={0.35} />
            <stop offset="100%" stopColor="#6C9CFC" stopOpacity={0} />
          </linearGradient>
          <linearGradient id="ctBar-sleep" x1="0%" y1="0%" x2="100%" y2="0%">
            {ctStops.map((s, i) => (
              <stop key={i} offset={s.offset} stopColor={s.color} />
            ))}
          </linearGradient>
        </defs>

        {/* Grid */}
        {yLabels.map((yl) => {
          const y = padY + (1 - yl.value) * chartH;
          return (
            <g key={yl.label}>
              <line x1={padX} y1={y} x2={padX + chartW} y2={y} stroke="rgba(255,255,255,0.06)" strokeWidth="1" />
              <text x={padX - 8} y={y + 4} textAnchor="end" fill="rgba(255,255,255,0.3)" fontSize="10" fontFamily="monospace">{yl.label}</text>
            </g>
          );
        })}

        {/* Time axis */}
        {timeLabels.map((tl) => {
          const x = padX + (tl.minute / duration) * chartW;
          return (
            <g key={tl.label}>
              <line x1={x} y1={padY} x2={x} y2={padY + chartH} stroke={tl.bold ? "rgba(255,255,255,0.25)" : "rgba(255,255,255,0.06)"} strokeWidth={tl.bold ? 1.5 : 1} strokeDasharray={tl.bold ? "none" : "3,3"} />
              <text x={x} y={padY + chartH + 14} textAnchor="middle" fill={tl.bold ? "rgba(255,255,255,0.7)" : "rgba(255,255,255,0.35)"} fontSize={tl.bold ? 11 : 9} fontWeight={tl.bold ? 700 : 400} fontFamily="monospace">{tl.label}</text>
            </g>
          );
        })}

        {/* Filled areas */}
        <path d={lightArea} fill="url(#lightGrad-sleep)" />
        <path d={musicArea} fill="url(#musicGrad-sleep)" />

        {/* Curves */}
        <path d={lightPath} fill="none" stroke={kelvinToRGB(3800)} strokeWidth="2" strokeLinecap="round" opacity="0.6" />
        <path d={musicPath} fill="none" stroke="#6C9CFC" strokeWidth="2.5" strokeLinecap="round" />

        {/* Key dots */}
        <circle cx={padX} cy={padY} r="3" fill="rgba(255,255,255,0.6)" />
        <circle cx={padX + (35 / duration) * chartW} cy={padY + chartH} r="3" fill="#6C9CFC" opacity="0.5" />

        {/* Colour temp bar */}
        <rect x={padX} y={H - 6} width={chartW} height={5} rx="2.5" fill="url(#ctBar-sleep)" />
      </svg>

      {/* Annotations */}
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: '4px 12px', justifyContent: 'center', padding: '6px 8px 2px' }}>
        {annotations.map((item, i) => (
          <div key={i} style={{ display: 'flex', alignItems: 'baseline', gap: 5, fontSize: 10 }}>
            <span style={{ fontFamily: 'monospace', color: item.time === 'T' ? 'rgba(255,255,255,0.7)' : 'rgba(255,255,255,0.45)', fontWeight: item.time === 'T' ? 700 : 600, minWidth: 28, textAlign: 'right' }}>{item.time}</span>
            <span style={{ color: 'rgba(255,255,255,0.3)' }}>{item.desc}</span>
          </div>
        ))}
      </div>

      {/* Formula */}
      <div style={{ textAlign: 'center', padding: '6px 0 2px' }}>
        <span style={{ fontSize: 10, fontFamily: 'monospace', color: '#6C9CFC', opacity: 0.6 }}>volume = start &times; e</span>
        <sup style={{ fontSize: 8, fontFamily: 'monospace', color: '#6C9CFC', opacity: 0.6 }}>-4&middot;progress</sup>
        <span style={{ fontSize: 9, fontFamily: 'monospace', color: 'rgba(255,255,255,0.25)', marginLeft: 8 }}>logarithmic decay &middot; perceived as steady decrease</span>
      </div>
    </div>
  );
}
