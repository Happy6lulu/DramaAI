import React from 'react';
import { Film, Save, Wand2 } from 'lucide-react';
import { CAMERA_MOTION_OPTIONS, formatDuration, isMock, statusMeta } from '../utils/storyboard';

const FIELD_CLASS = 'w-full rounded-xl bg-slate-50/80 px-3.5 py-2.5 text-sm text-slate-800 focus:outline-none focus:ring-2 focus:ring-indigo-500/25';

export default function ShotCard({ shot, draft, issues, isSelected, disabled, onEdit, onSave, onRepair, onSelect }) {
  const fields = draft ?? shot;
  const status = statusMeta(shot.status);
  const invalid = issues.length > 0;
  const hasMotion = CAMERA_MOTION_OPTIONS.some(({ value }) => value === fields.camera_motion);

  return (
    <article id={`shot-${shot.id}`} onFocus={() => onSelect(shot.id)}
      className={`rounded-2xl bg-white p-5 shadow-xs ring-1 scroll-mt-20 ${invalid ? 'ring-rose-300' : isSelected ? 'ring-indigo-300' : 'ring-slate-200/80'}`}>
      <div className="flex flex-col gap-5 sm:flex-row">
        <div className="flex w-24 h-40 sm:w-28 sm:h-48 shrink-0 flex-col items-center justify-center gap-2 overflow-hidden rounded-xl bg-indigo-50 text-center text-xs text-indigo-700">
          {shot.image_url && !isMock(shot.image_url)
            ? <img src={shot.image_url} className="w-full h-full object-cover" alt={`第 ${shot.shot_index} 镜画面`} loading="lazy" />
            : <><Film className="w-5 h-5" />{isMock(shot.image_url) ? 'Mock 图片' : '画面待生成'}</>}
        </div>
        <div className="flex-1 min-w-0 space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex flex-wrap items-center gap-2 text-xs text-slate-500">
              <h2 className="text-sm font-bold text-slate-900">第 {shot.shot_index} 镜</h2>
              <span className={`inline-flex items-center gap-1.5 rounded-full border px-2 py-0.5 ${status.badgeClass}`}>
                <span className={`h-1.5 w-1.5 rounded-full ${status.dotClass}`} />{status.zh} · {shot.status}
              </span>
              <span>版本 {shot.version}</span>
              <span>配音 {formatDuration(shot.audio_duration_ms)}</span>
            </div>
            <div className="flex gap-2">
              {invalid && <button type="button" onClick={() => onRepair(shot)} disabled={disabled || Boolean(draft)}
                className="inline-flex items-center gap-1 rounded-lg bg-rose-50 px-2.5 py-1 text-xs font-medium text-rose-700 hover:bg-rose-100 disabled:opacity-45">
                <Wand2 className="w-3.5 h-3.5" />修复
              </button>}
              <button type="button" onClick={() => onSave(shot)} disabled={disabled || !draft}
                className="inline-flex items-center gap-1 rounded-lg bg-indigo-600 px-2.5 py-1 text-xs font-medium text-white hover:bg-indigo-700 disabled:opacity-45">
                <Save className="w-3.5 h-3.5" />保存分镜
              </button>
            </div>
          </div>
          <fieldset disabled={disabled} className="space-y-3">
            <label className="block space-y-1 text-xs font-medium text-slate-600">
              <span className="flex justify-between">解说台词 <span className="text-slate-400">{fields.narration_text?.trim().length ?? 0} 字符</span></span>
              <textarea rows={4} value={fields.narration_text ?? ''} className={FIELD_CLASS}
                aria-invalid={issues.some(({ field }) => field === 'narration_text')}
                onChange={(event) => onEdit(shot, 'narration_text', event.target.value)} />
            </label>
            <label className="block space-y-1 text-xs font-medium text-slate-600">
              <span>画面描述</span>
              <textarea rows={2} value={fields.image_prompt ?? ''} className={FIELD_CLASS}
                aria-invalid={issues.some(({ field }) => field === 'image_prompt')}
                onChange={(event) => onEdit(shot, 'image_prompt', event.target.value)} />
            </label>
            <label className="flex items-center gap-2 text-xs font-medium text-slate-600">
              运镜
              <select value={fields.camera_motion ?? ''} onChange={(event) => onEdit(shot, 'camera_motion', event.target.value)}
                aria-invalid={issues.some(({ field }) => field === 'camera_motion')}
                className="rounded-lg bg-slate-50 px-2 py-1 text-xs text-slate-700">
                {!hasMotion && <option value={fields.camera_motion ?? ''} disabled>{fields.camera_motion || '请选择'}</option>}
                {CAMERA_MOTION_OPTIONS.map(({ value, label }) => <option key={value} value={value}>{label}</option>)}
              </select>
            </label>
          </fieldset>
          {draft && <p className="text-xs text-indigo-700">有未保存修改</p>}
          {invalid && <ul className="space-y-1 rounded-lg bg-rose-50 p-2 text-xs text-rose-700">
            {issues.map(({ field, reason }) => <li key={`${field}-${reason}`}>镜头 ID {shot.id} · {reason}</li>)}
          </ul>}
        </div>
      </div>
    </article>
  );
}
