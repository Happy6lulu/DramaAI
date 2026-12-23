import React from 'react';

const SCENE_THEMES = {
  rain_tearing: {
    bg: 'from-slate-800 via-sky-950 to-indigo-950',
    accent: '#38bdf8',
    tag: '雨夜退婚 · 第一幕',
  },
  crowd_gaze: {
    bg: 'from-slate-800 via-slate-700 to-amber-950',
    accent: '#fbbf24',
    tag: '众人讥讽 · 第二幕',
  },
  jade_awakening: {
    bg: 'from-emerald-950 via-teal-900 to-slate-900',
    accent: '#34d399',
    tag: '古玉苏醒 · 第三幕',
  },
  spirit_forge: {
    bg: 'from-amber-950 via-orange-950 to-slate-900',
    accent: '#f59e0b',
    tag: '石窟重铸 · 第四幕',
  },
  secret_realm: {
    bg: 'from-sky-950 via-indigo-900 to-slate-900',
    accent: '#60a5fa',
    tag: '苍梧大比 · 第五幕',
  },
  empress_vow: {
    bg: 'from-indigo-950 via-violet-950 to-slate-900',
    accent: '#a78bfa',
    tag: '一剑破阵 · 第六幕',
  },
};

/**
 * 轻量纯前端矢量分镜画稿占位组件
 * 支持 6 幕独立场景构图，零外链依赖，离线即时渲染
 */
export default function ShotArtwork({
  theme = 'rain_tearing',
  shotIndex = 1,
  compact = false,
  isError = false,
  isPending = false,
}) {
  const palette = SCENE_THEMES[theme] || SCENE_THEMES.rain_tearing;

  if (isError) {
    return (
      <div className="relative h-full w-full overflow-hidden bg-rose-50 flex flex-col items-center justify-center text-rose-500 p-3">
        <div className="w-10 h-10 rounded-full bg-rose-100 border border-rose-200 flex items-center justify-center mb-2">
          <span className="text-sm font-bold">!</span>
        </div>
        <span className={compact ? 'text-[10px] font-medium text-center' : 'text-xs font-semibold text-center'}>
          画面待校验修复
        </span>
      </div>
    );
  }

  if (isPending) {
    return (
      <div className="relative h-full w-full overflow-hidden bg-slate-100 flex flex-col items-center justify-center text-slate-400 p-3">
        <div className="w-8 h-8 rounded-lg border-2 border-dashed border-slate-300 mb-1.5" />
        <span className={compact ? 'text-[10px] font-medium' : 'text-xs font-medium'}>
          待生成 · 第 {shotIndex} 幕
        </span>
      </div>
    );
  }

  return (
    <div className={`relative h-full w-full overflow-hidden bg-gradient-to-b ${palette.bg} select-none`}>
      <svg
        viewBox="0 0 270 480"
        preserveAspectRatio="xMidYMid slice"
        className="h-full w-full opacity-95"
      >
        <defs>
          <radialGradient id={`glow-${theme}-${compact ? 'c' : 'f'}`} cx="50%" cy="38%" r="55%">
            <stop offset="0%" stopColor={palette.accent} stopOpacity="0.48" />
            <stop offset="100%" stopColor={palette.accent} stopOpacity="0" />
          </radialGradient>
        </defs>

        <rect width="270" height="480" fill={`url(#glow-${theme}-${compact ? 'c' : 'f'})`} />

        <path
          d="M0 320 Q65 265 135 295 T270 280 L270 480 L0 480 Z"
          fill="rgba(15, 23, 42, 0.5)"
        />
        <path
          d="M-10 370 Q80 330 165 360 T280 340 L280 480 L-10 480 Z"
          fill="rgba(15, 23, 42, 0.72)"
        />

        {theme === 'rain_tearing' && (
          <g>
            {[28, 64, 102, 145, 188, 224, 250].map((x, idx) => (
              <line
                key={x}
                x1={x}
                y1={20 + (idx % 3) * 35}
                x2={x - 16}
                y2={130 + (idx % 3) * 45}
                stroke="rgba(186, 230, 253, 0.35)"
                strokeWidth="1.4"
                strokeLinecap="round"
              />
            ))}
            <polygon points="88,165 128,150 135,190 95,204" fill="#fb7185" opacity="0.88" />
            <polygon points="148,185 186,178 176,222 140,214" fill="#f43f5e" opacity="0.82" />
            <circle cx="135" cy="245" r="24" fill="#e2e8f0" opacity="0.9" />
            <path d="M98 340 Q135 270 172 340 L184 440 L86 440 Z" fill="#f8fafc" opacity="0.85" />
          </g>
        )}

        {theme === 'crowd_gaze' && (
          <g>
            <circle cx="58" cy="110" r="18" fill="#f59e0b" opacity="0.82" />
            <circle cx="212" cy="110" r="18" fill="#f59e0b" opacity="0.82" />
            <line x1="20" y1="88" x2="250" y2="88" stroke="#cbd5e1" strokeWidth="3" opacity="0.4" />
            <circle cx="72" cy="242" r="20" fill="#cbd5e1" opacity="0.65" />
            <path d="M44 335 Q72 268 100 335 Z" fill="#94a3b8" opacity="0.6" />
            <circle cx="138" cy="232" r="23" fill="#e2e8f0" opacity="0.82" />
            <path d="M104 345 Q138 262 172 345 Z" fill="#cbd5e1" opacity="0.72" />
            <circle cx="204" cy="246" r="19" fill="#cbd5e1" opacity="0.62" />
            <path d="M176 335 Q204 270 232 335 Z" fill="#94a3b8" opacity="0.58" />
          </g>
        )}

        {theme === 'jade_awakening' && (
          <g>
            <circle
              cx="135"
              cy="225"
              r="78"
              fill="none"
              stroke="#fde047"
              strokeWidth="1.5"
              strokeDasharray="6 6"
              opacity="0.72"
            />
            <circle cx="135" cy="225" r="54" fill="none" stroke="#34d399" strokeWidth="2" opacity="0.85" />
            <ellipse cx="135" cy="225" rx="34" ry="48" fill="#10b981" stroke="#a7f3d0" strokeWidth="3" />
            <ellipse cx="135" cy="225" rx="12" ry="18" fill="#064e3b" />
            {[
              [82, 165],
              [192, 178],
              [96, 286],
              [184, 275],
              [135, 132],
            ].map(([cx, cy], i) => (
              <circle key={i} cx={cx} cy={cy} r="4" fill="#fef08a" opacity="0.92" />
            ))}
          </g>
        )}

        {theme === 'spirit_forge' && (
          <g>
            {/* 石窟破晓光柱与打坐突破灵环 */}
            <polygon points="105,0 165,0 205,360 65,360" fill="rgba(251, 191, 36, 0.16)" />
            <ellipse
              cx="135"
              cy="300"
              rx="86"
              ry="24"
              fill="none"
              stroke="#fbbf24"
              strokeWidth="2"
              strokeDasharray="8 5"
              opacity="0.8"
            />
            <ellipse
              cx="135"
              cy="300"
              rx="56"
              ry="15"
              fill="none"
              stroke="#34d399"
              strokeWidth="1.8"
              opacity="0.85"
            />
            <circle cx="135" cy="215" r="22" fill="#f8fafc" opacity="0.92" />
            <path d="M90 302 Q135 236 180 302 Z" fill="#fef3c7" opacity="0.88" />
          </g>
        )}

        {theme === 'secret_realm' && (
          <g>
            {/* 云海演武石阶 */}
            <ellipse cx="70" cy="210" rx="85" ry="26" fill="rgba(224, 242, 254, 0.22)" />
            <ellipse cx="205" cy="240" rx="80" ry="24" fill="rgba(224, 242, 254, 0.18)" />
            <polygon points="88,450 182,450 156,280 114,280" fill="rgba(148, 163, 184, 0.4)" />
            <circle cx="135" cy="215" r="20" fill="#f1f5f9" opacity="0.92" />
            <path d="M106 315 Q135 238 164 315 L168 380 L102 380 Z" fill="#e0f2fe" opacity="0.86" />
            <line x1="158" y1="220" x2="108" y2="325" stroke="#cbd5e1" strokeWidth="3" />
          </g>
        )}

        {theme === 'empress_vow' && (
          <g>
            <line x1="135" y1="45" x2="135" y2="390" stroke="#fde047" strokeWidth="2.5" opacity="0.7" />
            <line x1="65" y1="115" x2="205" y2="295" stroke="#c4b5fd" strokeWidth="1.6" opacity="0.5" />
            <line x1="205" y1="115" x2="65" y2="295" stroke="#c4b5fd" strokeWidth="1.6" opacity="0.5" />
            <circle cx="135" cy="215" r="30" fill="#f1f5f9" opacity="0.92" />
            <circle cx="124" cy="212" r="3.2" fill="#f59e0b" />
            <circle cx="146" cy="212" r="3.2" fill="#f59e0b" />
            <path d="M84 352 Q135 258 186 352 L198 465 L72 465 Z" fill="#e2e8f0" opacity="0.88" />
          </g>
        )}
      </svg>

      {!compact && (
        <div className="absolute top-3 left-3 px-2.5 py-0.5 rounded-full bg-slate-900/55 backdrop-blur-xs text-[11px] font-medium text-white/95 border border-white/15">
          第 {shotIndex} 镜 · {palette.tag}
        </div>
      )}
    </div>
  );
}
