import { useEffect, useRef, useState } from 'react';

export type BitMood = 'idle' | 'working' | 'waiting' | 'happy';

// Shapes from the Dynamic Island's Bit (24×24 units).
const BODY = 'M6.2,18.6 C6.2,21.8 8.2,23.6 12,23.6 C15.8,23.6 17.8,21.8 17.8,18.6 Z';
const STRINGS = 'M10.7,18.8 L10.5,21 M13.3,18.8 L13.5,21';
const EARS = 'M3.6,10.4 L4.6,2.2 L10.4,6.4 Z M20.4,10.4 L19.4,2.2 L13.6,6.4 Z';
const INNER_EARS = 'M5.4,4.6 L6.1,8 L8.4,6.4 Z M18.6,4.6 L17.9,8 L15.6,6.4 Z';
const HOOD = 'M12,4.4 C18.5,4.4 21.6,8.5 21.6,13.2 C21.6,17.7 17.7,20.2 12,20.2 C6.3,20.2 2.4,17.7 2.4,13.2 C2.4,8.5 5.5,4.4 12,4.4 Z';
const FACE = 'M12,7.3 C16.9,7.3 19.2,10.1 19.2,13.4 C19.2,16.7 16.3,18.6 12,18.6 C7.7,18.6 4.8,16.7 4.8,13.4 C4.8,10.1 7.1,7.3 12,7.3 Z';
const NOSE = 'M11.35,15.95 L12.65,15.95 L12,16.7 Z';
const MOUTH = 'M10.9,17.1 Q11.45,17.7 12,17.1 Q12.55,17.7 13.1,17.1';
const HAPPY_EYES = 'M6.8,14.4 Q8.25,12.1 9.7,14.4 M14.3,14.4 Q15.75,12.1 17.2,14.4';

const HOODIE: Record<BitMood, string> = { idle: '#3D444D', working: '#184D84', waiting: '#7F591D', happy: '#1F6A3A' };
const RIM = '#5A636E';
const PINK = '#FF8FA3';

// PatPat (after the Minecraft mod, as on the PC): a pixel hand pats the head in 5 frames of 60 ms.
const PAT_LIFT = [-3.4, -1.8, 0.5, -0.8, -2.8];
const PAT_SQUASH = [1, 0.95, 0.8, 0.9, 1];
const PAT_X = [1, 1.03, 1.12, 1.06, 1];
const PAT_Y = [1, 0.96, 0.82, 0.9, 1];
const HAND = [
  '......OOOOOOOCCO',
  '.....OSSSSSSSOCC',
  '...OOSSSSSSSSSOC',
  '..OSSSSSSSSSSSOC',
  '.OSSSSSSSSSSSDO.',
  'OSSDSSDSSDSSDO..',
  'OSSDSSDSSDSDO...',
  'OSSOSSOSSOSO....',
  '.OO.OO.OO.O.....',
];
const HAND_COLORS: Record<string, string> = { O: '#3B2A2A', S: '#FFD7B5', D: '#E3A884', C: '#4A90E2' };
const HEART = ['XX.XX', 'XXXXX', '.XXX.', '..X..'];
const HEAD_TOP = 4.4;
const HAND_PX = 0.9;

function Pixels({ rows, x, y, unit, color }: { rows: string[]; x: number; y: number; unit: number; color: (c: string) => string | undefined }) {
  return (
    <>
      {rows.flatMap((row, r) =>
        [...row].map((ch, c) => {
          const fill = color(ch);
          return fill ? <rect key={`${r}-${c}`} x={x + c * unit} y={y + r * unit} width={unit * 1.04} height={unit * 1.04} fill={fill} /> : null;
        }),
      )}
    </>
  );
}

/** Bit, the hooded kitten of the Dynamic Island. Tap it for a pat; hold to keep patting. */
export function Bit({ mood = 'idle', size = 88 }: { mood?: BitMood; size?: number }) {
  const [frame, setFrame] = useState(-1);
  const [patted, setPatted] = useState(false);
  const [hearts, setHearts] = useState<{ id: number; x: number }[]>([]);
  const timers = useRef<number[]>([]);
  const hold = useRef<number | null>(null);

  useEffect(() => () => { timers.current.forEach(clearTimeout); if (hold.current) clearInterval(hold.current); }, []);

  const pat = () => {
    setPatted(true);
    const id = Date.now() + Math.random();
    setHearts((h) => [...h, { id, x: 4 + Math.random() * 14 }]);
    timers.current.push(window.setTimeout(() => setHearts((h) => h.filter((x) => x.id !== id)), 750));
    PAT_Y.forEach((_, i) => timers.current.push(window.setTimeout(() => setFrame(i), i * 60)));
    timers.current.push(window.setTimeout(() => setFrame(-1), PAT_Y.length * 60));
    timers.current.push(window.setTimeout(() => setPatted(false), 1100));
    if ('vibrate' in navigator) navigator.vibrate?.(8);
  };

  const shown: BitMood = patted ? 'happy' : mood;
  const f = frame;
  const handW = 16 * HAND_PX;
  const handH = 9 * HAND_PX;
  const handLeft = 12 - handW / 2 + 0.8;
  const handTop = HEAD_TOP - handH + 0.6;
  const lift = f >= 0 ? (23.5 - HEAD_TOP) * (1 - PAT_Y[f]) + PAT_LIFT[f] : 0;

  return (
    <button
      className={`bit bit-${shown}`}
      aria-label="Bit, o mascote. Toque para fazer carinho"
      style={{ width: size, height: size }}
      onPointerDown={() => {
        pat();
        hold.current = window.setInterval(pat, 330);
      }}
      onPointerUp={() => { if (hold.current) clearInterval(hold.current); hold.current = null; }}
      onPointerLeave={() => { if (hold.current) clearInterval(hold.current); hold.current = null; }}
    >
      <svg viewBox="-2 -4 28 28" width={size} height={size} aria-hidden="true" overflow="visible">
        <g transform={f >= 0 ? `translate(12 23.5) scale(${PAT_X[f]} ${PAT_Y[f]}) translate(-12 -23.5)` : undefined}>
          <g className="bit-hop">
            <path d={BODY} fill={HOODIE[shown]} />
            <path d={STRINGS} stroke="rgb(255 255 255 / 0.85)" strokeWidth={0.55} strokeLinecap="round" fill="none" />
            <path d={EARS} fill={HOODIE[shown]} stroke={HOODIE[shown]} strokeWidth={1.4} strokeLinejoin="round" />
            <path d={INNER_EARS} fill={PINK} />
            <path d={HOOD} fill={HOODIE[shown]} stroke={RIM} strokeWidth={0.45} />
            <path d={FACE} fill="#1F2328" stroke={RIM} strokeWidth={0.35} />
            <ellipse cx={6.7} cy={16.8} rx={1.1} ry={0.6} fill={PINK} opacity={0.45} />
            <ellipse cx={17.3} cy={16.8} rx={1.1} ry={0.6} fill={PINK} opacity={0.45} />
            {shown === 'happy' ? (
              <path d={HAPPY_EYES} stroke="#fff" strokeWidth={1.4} strokeLinecap="round" fill="none" />
            ) : (
              [8.25, 15.75].map((x) => {
                const grow = shown === 'waiting' ? 1.15 : 1;
                const inward = x < 12 ? 0.35 : -0.35;
                return (
                  <g key={x} className="bit-eye" style={{ transformOrigin: `${x}px 13.6px` }}>
                    <ellipse cx={x} cy={13.6} rx={2.1 * grow} ry={2.4 * grow} fill="#fff" />
                    <ellipse cx={x + inward} cy={13.85} rx={1.05} ry={1.35} fill="#1C1C1E" />
                    <circle cx={x - 0.15 + inward} cy={13.2} r={0.45} fill="#fff" />
                  </g>
                );
              })
            )}
            <path d={NOSE} fill={PINK} />
            <path d={MOUTH} stroke={RIM} strokeWidth={0.55} strokeLinecap="round" fill="none" />
          </g>
        </g>
        {f >= 0 && (
          <g transform={`translate(0 ${lift}) translate(${handLeft + handW / 2} ${handTop + handH}) scale(1 ${PAT_SQUASH[f]}) translate(${-(handLeft + handW / 2)} ${-(handTop + handH)})`}>
            <Pixels rows={HAND} x={handLeft} y={handTop} unit={HAND_PX} color={(c) => HAND_COLORS[c]} />
          </g>
        )}
        {hearts.map((h) => (
          <g key={h.id} className="bit-heart">
            <Pixels rows={HEART} x={h.x} y={HEAD_TOP - 1.5} unit={0.7} color={(c) => (c === 'X' ? '#FF4D6D' : undefined)} />
          </g>
        ))}
      </svg>
    </button>
  );
}
