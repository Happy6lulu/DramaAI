import React from 'react';
import {
  Wand2,
  RotateCcw,
  Trash2,
  Clock,
  AlertCircle,
  Subtitles,
} from 'lucide-react';
import {
  CAMERA_MOTION_OPTIONS,
  MAX_NARRATION_LENGTH,
  SHOT_STATUS,
  STATUS_META,
} from '../data/mockData';
import {
  formatDurationSec,
  splitNarrationToSubtitles,
  validateShot,
} from '../utils/validation';
import ShotArtwork from './ShotArtwork';

export default function ShotCard({
  shot,
  isSelected,
  isGenerating,
  onSelect,
  onUpdateField,
  onRepairShot,
  onRerunShot,
  onDeleteShot,
  cardRef,
}) {
  const validation = validateShot(shot);
  const effectiveStatus = validation.isValid
    ? shot.status
    : SHOT_STATUS.VALIDATION_ERROR;
  const statusMeta = STATUS_META[effectiveStatus] || STATUS_META.PENDING;
  const narrationLen = (shot.narration_text || '').trim().length;
  const isOverLimit = narrationLen > MAX_NARRATION_LENGTH;
  const hasError =
    effectiveStatus === SHOT_STATUS.VALIDATION_ERROR ||
    effectiveStatus === SHOT_STATUS.FAILED;

  const subtitleCount = splitNarrationToSubtitles(shot.narration_text).length;

  return (
    <article
      ref={cardRef}
      onClick={() => onSelect(shot.id)}
      className={`rounded-2xl bg-white p-5 transition-all cursor-pointer ${
        hasError
          ? 'ring-1 ring-rose-300 bg-rose-50/15 shadow-xs'
          : isSelected
          ? 'ring-1 ring-indigo-300 shadow-sm'
          : 'ring-1 ring-slate-200/80 hover:ring-slate-300 shadow-2xs'
      }`}
    >
      <div className="flex flex-col sm:flex-row gap-5">
        {/* 左侧极简 9:16 缩略图 */}
        <div className="w-24 h-40 sm:w-28 sm:h-48 rounded-xl overflow-hidden bg-slate-100 shrink-0 self-start">
          <ShotArtwork
            theme={shot.scene_theme}
            shotIndex={shot.shot_index}
            compact
            isError={hasError}
            isPending={
              effectiveStatus === SHOT_STATUS.PENDING ||
              effectiveStatus === SHOT_STATUS.AUDIO_DONE
            }
          />
        </div>

        {/* 右侧主体：极简信息层级 */}
        <div className="flex-1 min-w-0 flex flex-col justify-between gap-3.5">
          {/* 顶行：序号 + 状态圆点 + 预计时长 + 自动切分字幕 + 操作小按钮 */}
          <div className="flex items-center justify-between gap-2 flex-wrap">
            <div className="flex items-center gap-2.5 flex-wrap">
              <span className="text-sm font-bold text-slate-900">
                第 {shot.shot_index} 镜
              </span>

              <span className="inline-flex items-center gap-1.5 text-xs text-slate-500">
                <span
                  className={`w-2 h-2 rounded-full ${statusMeta.dotClass}`}
                />
                {statusMeta.zh}
              </span>

              {shot.is_reused && effectiveStatus === SHOT_STATUS.DONE && (
                <span className="text-[11px] font-medium px-2 py-0.5 rounded-full bg-emerald-50 text-emerald-700">
                  已复用
                </span>
              )}

              <span className="inline-flex items-center gap-1 text-xs text-slate-500 bg-slate-100/80 px-2 py-0.5 rounded-full tabular-nums">
                <Clock className="w-3 h-3 text-indigo-500" />
                预计时长 {formatDurationSec(shot.audio_duration_ms)}
              </span>

              <span className="inline-flex items-center gap-1 text-xs text-slate-500 bg-slate-100/80 px-2 py-0.5 rounded-full tabular-nums">
                <Subtitles className="w-3 h-3 text-sky-500" />
                自动切分字幕 {subtitleCount} 条
              </span>
            </div>

            {/* 小巧操作按钮 */}
            <div
              className="flex items-center gap-1"
              onClick={(e) => e.stopPropagation()}
            >
              <button
                type="button"
                onClick={() => onRepairShot(shot.id)}
                disabled={isGenerating}
                className={`inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-xs font-medium transition cursor-pointer disabled:opacity-45 ${
                  hasError
                    ? 'bg-rose-600 text-white hover:bg-rose-700'
                    : 'text-slate-600 hover:text-indigo-700 hover:bg-indigo-50'
                }`}
              >
                <Wand2 className="w-3.5 h-3.5" />
                修复
              </button>

              <button
                type="button"
                onClick={() => onRerunShot(shot.id)}
                disabled={isGenerating || !validation.isValid}
                className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-xs font-medium text-slate-600 hover:text-slate-900 hover:bg-slate-100 disabled:opacity-40 disabled:cursor-not-allowed transition cursor-pointer"
              >
                <RotateCcw className="w-3.5 h-3.5" />
                重做
              </button>

              <button
                type="button"
                onClick={() => onDeleteShot(shot.id)}
                disabled={isGenerating}
                title="删除此镜"
                className="p-1.5 rounded-lg text-slate-400 hover:text-rose-600 hover:bg-rose-50 disabled:opacity-40 transition cursor-pointer"
              >
                <Trash2 className="w-3.5 h-3.5" />
              </button>
            </div>
          </div>

          {/* 解说台词编辑 + 字数统计（上限 300 字） */}
          <div className="space-y-1.5" onClick={(e) => e.stopPropagation()}>
            <div className="flex items-center justify-between">
              <label className="text-xs font-medium text-slate-500">
                解说台词
              </label>
              <span
                className={`text-xs tabular-nums ${
                  validation.hasNarrationError
                    ? 'text-rose-600 font-semibold'
                    : 'text-slate-400'
                }`}
              >
                {narrationLen} / {MAX_NARRATION_LENGTH} 字
              </span>
            </div>

            <textarea
              rows={4}
              value={shot.narration_text}
              onChange={(e) =>
                onUpdateField(shot.id, 'narration_text', e.target.value)
              }
              placeholder="输入当前幕的配音解说台词（建议 160~220 字，上限 300 字）..."
              className={`w-full rounded-xl px-3.5 py-2.5 text-xs sm:text-[13px] leading-relaxed resize-y transition focus:outline-none focus:ring-2 ${
                validation.hasNarrationError
                  ? 'bg-rose-50/80 text-rose-900 ring-1 ring-rose-300 focus:ring-rose-500/30'
                  : 'bg-slate-50/80 hover:bg-slate-100/70 focus:bg-white text-slate-800 focus:ring-indigo-500/25'
              }`}
            />

            {validation.hasNarrationError && (
              <p className="flex items-center gap-1 text-xs text-rose-600">
                <AlertCircle className="w-3.5 h-3.5 shrink-0" />
                {isOverLimit
                  ? `台词超出 ${narrationLen - MAX_NARRATION_LENGTH} 字（上限 ${MAX_NARRATION_LENGTH} 字），建议拆分成两镜`
                  : '解说台词不能为空'}
              </p>
            )}
          </div>

          {/* 画面描述 + 轻量运镜选择 */}
          <div className="space-y-1.5" onClick={(e) => e.stopPropagation()}>
            <div className="flex items-center justify-between gap-2">
              <label className="text-xs font-medium text-slate-500">
                画面描述
              </label>
              <div className="flex items-center gap-1.5">
                <span className="text-xs text-slate-400">运镜</span>
                <select
                  value={shot.camera_motion}
                  onChange={(e) =>
                    onUpdateField(shot.id, 'camera_motion', e.target.value)
                  }
                  aria-label="运镜方式"
                  className="text-xs font-medium text-slate-600 bg-slate-50 hover:bg-slate-100 rounded-lg px-2 py-1 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 cursor-pointer"
                >
                  {CAMERA_MOTION_OPTIONS.map((opt) => (
                    <option key={opt.value} value={opt.value}>
                      {opt.shortLabel}
                    </option>
                  ))}
                </select>
              </div>
            </div>

            <textarea
              rows={2}
              value={shot.image_prompt}
              onChange={(e) =>
                onUpdateField(shot.id, 'image_prompt', e.target.value)
              }
              placeholder="描述画面景别、人物神态与光影氛围..."
              className={`w-full rounded-xl px-3.5 py-2 text-xs leading-relaxed resize-none transition focus:outline-none focus:ring-2 ${
                validation.hasPromptError
                  ? 'bg-rose-50/80 text-rose-900 placeholder:text-rose-400 ring-1 ring-rose-300 focus:ring-rose-500/30'
                  : 'bg-slate-50/80 hover:bg-slate-100/70 focus:bg-white text-slate-600 focus:ring-indigo-500/25'
              }`}
            />

            {validation.hasPromptError && (
              <p className="flex items-center gap-1 text-xs text-rose-600">
                <AlertCircle className="w-3.5 h-3.5 shrink-0" />
                画面描述不能为空，请补充或点击右上角“修复”
              </p>
            )}
          </div>
        </div>
      </div>
    </article>
  );
}
