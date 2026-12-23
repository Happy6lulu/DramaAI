import React, { useEffect, useMemo, useState } from 'react';
import {
  Play,
  Pause,
  Download,
  ArrowLeft,
  CheckCircle2,
  Clock,
  Move,
  AlertCircle,
  Pencil,
  ChevronLeft,
  ChevronRight,
  Subtitles,
} from 'lucide-react';
import {
  CAMERA_MOTION_OPTIONS,
  MAX_NARRATION_LENGTH,
  SHOT_STATUS,
} from '../data/mockData';
import {
  formatDurationChinese,
  formatDurationSec,
  formatTimecode,
  splitNarrationToSubtitles,
  validateShot,
} from '../utils/validation';
import ShotArtwork from './ShotArtwork';

export default function StepPreviewVideo({
  projectTitle,
  shots,
  selectedShotId,
  onSelectShot,
  onUpdateField,
  onPrevStep,
  onExport,
  rerenderNotice,
  errorCount,
}) {
  // 默认开启短字幕轮播预览，让 9:16 画面呈现真实短视频字幕节奏
  const [isPlaying, setIsPlaying] = useState(true);
  const [subtitleIdx, setSubtitleIdx] = useState(0);

  const selectedShot =
    shots.find((s) => s.id === selectedShotId) || shots[0] || null;

  const subtitles = useMemo(
    () => splitNarrationToSubtitles(selectedShot?.narration_text || ''),
    [selectedShot?.narration_text]
  );

  // 切换镜头时重置短字幕游标到第 1 条
  useEffect(() => {
    setSubtitleIdx(0);
  }, [selectedShot?.id]);

  // 台词缩短后防止字幕游标越界
  useEffect(() => {
    if (subtitleIdx >= subtitles.length && subtitles.length > 0) {
      setSubtitleIdx(0);
    }
  }, [subtitleIdx, subtitles.length]);

  // 短字幕轮播（每 2.4 秒切换下一条短字幕；播完当前幕自动进入下一幕）
  useEffect(() => {
    if (!isPlaying || !selectedShot || subtitles.length === 0) return;

    const timer = setTimeout(() => {
      if (subtitleIdx < subtitles.length - 1) {
        setSubtitleIdx((prev) => prev + 1);
      } else {
        const currentIndex = shots.findIndex((s) => s.id === selectedShot.id);
        const nextIndex = (currentIndex + 1) % shots.length;
        onSelectShot(shots[nextIndex].id);
        setSubtitleIdx(0);
      }
    }, 2400);

    return () => clearTimeout(timer);
  }, [isPlaying, subtitleIdx, subtitles.length, selectedShot, shots, onSelectShot]);

  const totalDurationMs = shots.reduce(
    (sum, s) => sum + (s.audio_duration_ms || 0),
    0
  );

  // 计算每镜起止时间（mm:ss）
  let cursorMs = 0;
  const timelineSegments = shots.map((shot) => {
    const startMs = cursorMs;
    const endMs = cursorMs + (shot.audio_duration_ms || 0);
    cursorMs = endMs;
    const pct =
      totalDurationMs > 0
        ? ((shot.audio_duration_ms || 0) / totalDurationMs) * 100
        : 100 / Math.max(shots.length, 1);
    return { shot, startMs, endMs, pct };
  });

  const activeValidation = selectedShot ? validateShot(selectedShot) : null;
  const activeIsError =
    selectedShot &&
    (!activeValidation?.isValid ||
      selectedShot.status === SHOT_STATUS.VALIDATION_ERROR ||
      selectedShot.status === SHOT_STATUS.FAILED);
  const activeIsPending =
    selectedShot &&
    (selectedShot.status === SHOT_STATUS.PENDING ||
      selectedShot.status === SHOT_STATUS.AUDIO_DONE);

  const motionMeta = CAMERA_MOTION_OPTIONS.find(
    (m) => m.value === selectedShot?.camera_motion
  );
  const activeSegment = timelineSegments.find(
    (seg) => seg.shot.id === selectedShot?.id
  );
  const narrationLen = (selectedShot?.narration_text || '').trim().length;
  const currentSubtitleText =
    subtitles[subtitleIdx] || '（暂无解说字幕）';

  const handleStepSubtitle = (delta) => {
    if (subtitles.length === 0) return;
    setSubtitleIdx((prev) => (prev + delta + subtitles.length) % subtitles.length);
  };

  return (
    <div className="max-w-3xl mx-auto w-full py-6 sm:py-8 px-4 space-y-6">
      {/* 顶部标题栏 */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        <div>
          <h1 className="text-xl font-bold text-slate-900 tracking-tight">
            预览成片
          </h1>
          <p className="text-xs text-slate-500 mt-1 truncate max-w-md tabular-nums">
            {projectTitle} · 9:16 竖屏 · 总时长 {formatDurationChinese(totalDurationMs)}
          </p>
        </div>

        <div className="flex items-center gap-2.5">
          <button
            type="button"
            onClick={onPrevStep}
            className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-xl text-xs font-medium text-slate-600 bg-white hover:bg-slate-100 border border-slate-200/90 transition cursor-pointer"
          >
            <ArrowLeft className="w-3.5 h-3.5" />
            返回调整分镜
          </button>

          <button
            type="button"
            onClick={onExport}
            disabled={errorCount > 0 || shots.length === 0}
            title={
              errorCount > 0
                ? '存在异常镜头，请先调整台词后再导出'
                : '导出最终成片'
            }
            className="inline-flex items-center gap-1.5 px-4 py-2 rounded-xl text-xs sm:text-sm font-semibold text-white bg-indigo-600 hover:bg-indigo-700 disabled:bg-slate-300 disabled:cursor-not-allowed shadow-xs transition cursor-pointer"
          >
            <Download className="w-4 h-4" />
            导出成片
          </button>
        </div>
      </div>

      {/* 主预览卡片：9:16 竖屏播放器 + 短字幕轮播 + 6 镜时间轴 + 快速改词 */}
      <div className="bg-white rounded-2xl border border-slate-200/80 shadow-xs p-6 sm:p-8 space-y-7">
        {/* 9:16 竖屏模拟视频播放器 */}
        <div className="flex flex-col items-center">
          <div className="relative w-full max-w-[264px] aspect-[9/16] rounded-2xl overflow-hidden border border-slate-200 bg-slate-900 shadow-lg">
            {selectedShot ? (
              <>
                <div
                  className={`h-full w-full transition-transform duration-500 ${
                    !activeIsError && !activeIsPending
                      ? `animate-motion-${selectedShot.camera_motion}`
                      : ''
                  }`}
                  style={{
                    animationPlayState: isPlaying ? 'running' : 'paused',
                  }}
                >
                  <ShotArtwork
                    theme={selectedShot.scene_theme}
                    shotIndex={selectedShot.shot_index}
                    isError={activeIsError}
                    isPending={activeIsPending}
                  />
                </div>

                {/* 右上角运镜提示 */}
                <div className="absolute top-3 right-3">
                  <span className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full bg-slate-900/60 text-[11px] font-medium text-white backdrop-blur-xs">
                    <Move className="w-3 h-3 text-sky-300" />
                    {motionMeta?.shortLabel || '缓慢推进'}
                  </span>
                </div>

                {/* 居中底部短句轮播字幕预览（只展示当前 1 条短字幕，绝不糊满屏幕） */}
                <div className="absolute inset-x-3.5 bottom-6 flex flex-col items-center gap-1.5">
                  <div
                    className={`max-w-full px-3.5 py-2 rounded-xl text-center backdrop-blur-sm shadow-sm transition-all ${
                      activeValidation?.hasNarrationError
                        ? 'bg-rose-950/85 text-rose-100 ring-1 ring-rose-400/60'
                        : 'bg-slate-950/78 text-white'
                    }`}
                  >
                    <p className="text-[13px] font-semibold leading-snug tracking-wide">
                      {currentSubtitleText}
                    </p>
                  </div>

                  {/* 短字幕进度细条 */}
                  {subtitles.length > 1 && (
                    <div className="flex items-center gap-1 px-2 py-0.5 rounded-full bg-black/45 backdrop-blur-xs">
                      <span className="text-[10px] text-white/85 tabular-nums">
                        字幕 {subtitleIdx + 1} / {subtitles.length}
                      </span>
                    </div>
                  )}
                </div>
              </>
            ) : (
              <div className="h-full w-full flex items-center justify-center text-xs text-slate-400">
                暂无可预览镜头
              </div>
            )}
          </div>

          {/* 极简播控 + 短字幕手动切换条 */}
          <div className="mt-4 flex items-center justify-center gap-3 flex-wrap">
            <button
              type="button"
              onClick={() => setIsPlaying((prev) => !prev)}
              disabled={!selectedShot}
              className="inline-flex items-center gap-1.5 px-4 py-1.5 rounded-full text-xs font-semibold bg-slate-900 hover:bg-slate-800 text-white disabled:bg-slate-300 transition cursor-pointer"
            >
              {isPlaying ? (
                <>
                  <Pause className="w-3.5 h-3.5 fill-current" />
                  暂停轮播
                </>
              ) : (
                <>
                  <Play className="w-3.5 h-3.5 fill-current" />
                  继续播放
                </>
              )}
            </button>

            {/* 短字幕切句按钮 */}
            {subtitles.length > 1 && (
              <div className="inline-flex items-center gap-1 bg-slate-100 rounded-full px-1.5 py-1 text-xs text-slate-600">
                <button
                  type="button"
                  onClick={() => handleStepSubtitle(-1)}
                  aria-label="上一条短字幕"
                  className="p-0.5 rounded-full hover:bg-white transition cursor-pointer"
                >
                  <ChevronLeft className="w-3.5 h-3.5" />
                </button>
                <span className="px-1.5 text-[11px] tabular-nums">
                  短句 {subtitleIdx + 1}/{subtitles.length}
                </span>
                <button
                  type="button"
                  onClick={() => handleStepSubtitle(1)}
                  aria-label="下一条短字幕"
                  className="p-0.5 rounded-full hover:bg-white transition cursor-pointer"
                >
                  <ChevronRight className="w-3.5 h-3.5" />
                </button>
              </div>
            )}

            <span className="text-xs text-slate-500 tabular-nums">
              第 {selectedShot?.shot_index || '-'} 镜 ·{' '}
              {activeSegment
                ? `${formatTimecode(activeSegment.startMs)} – ${formatTimecode(
                    activeSegment.endMs
                  )}`
                : '00:00'}
            </span>
          </div>
        </div>

        {/* 增量重渲染提示（修改台词后出现） */}
        {rerenderNotice && (
          <div className="rounded-xl bg-emerald-50/90 border border-emerald-200/80 px-4 py-3 flex items-start gap-2.5">
            <CheckCircle2 className="w-4 h-4 text-emerald-600 shrink-0 mt-0.5" />
            <div className="text-xs">
              <p className="font-semibold text-emerald-900">
                {rerenderNotice.text}
              </p>
              {rerenderNotice.detail && (
                <p className="text-emerald-700 mt-0.5">{rerenderNotice.detail}</p>
              )}
            </div>
          </div>
        )}

        {/* 下方等比 6 镜时间轴条 */}
        <div className="space-y-3 pt-2 border-t border-slate-100">
          <div className="flex items-center justify-between gap-2 flex-wrap">
            <span className="text-xs font-semibold text-slate-700">
              多镜时间轴（共 {shots.length} 幕，点击可切换画面与修改台词）
            </span>
            <span className="inline-flex items-center gap-1 text-xs font-semibold text-indigo-600 tabular-nums">
              <Clock className="w-3.5 h-3.5" />
              总时长 {formatDurationChinese(totalDurationMs)}（
              {formatDurationSec(totalDurationMs)}）
            </span>
          </div>

          <div className="p-2 rounded-2xl bg-slate-50 border border-slate-200/70">
            <div className="flex items-stretch gap-1.5 h-14 w-full">
              {timelineSegments.map(({ shot, startMs, endMs, pct }) => {
                const isActive = shot.id === selectedShot?.id;
                const invalid = !validateShot(shot).isValid;

                return (
                  <button
                    key={shot.id}
                    type="button"
                    onClick={() => onSelectShot(shot.id)}
                    style={{ width: `${Math.max(pct, 10)}%` }}
                    title={`第 ${shot.shot_index} 镜 · ${formatDurationSec(
                      shot.audio_duration_ms
                    )}（${formatTimecode(startMs)}–${formatTimecode(endMs)}）`}
                    className={`rounded-xl px-2 py-2 flex flex-col justify-between items-start text-left transition-all overflow-hidden cursor-pointer ${
                      isActive
                        ? invalid
                          ? 'bg-rose-600 text-white shadow-sm ring-2 ring-rose-200'
                          : 'bg-indigo-600 text-white shadow-sm ring-2 ring-indigo-200'
                        : invalid
                        ? 'bg-rose-50 text-rose-700 ring-1 ring-rose-200 hover:bg-rose-100'
                        : 'bg-white text-slate-700 ring-1 ring-slate-200/80 hover:ring-indigo-300 hover:bg-indigo-50/40'
                    }`}
                  >
                    <div className="w-full flex items-center justify-between gap-1">
                      <span className="text-xs font-semibold truncate">
                        #{shot.shot_index}
                      </span>
                      <span
                        className={`text-[10px] tabular-nums shrink-0 ${
                          isActive ? 'text-white/90' : 'text-slate-400'
                        }`}
                      >
                        {formatDurationSec(shot.audio_duration_ms)}
                      </span>
                    </div>
                    <span
                      className={`text-[10px] tabular-nums truncate w-full ${
                        isActive ? 'text-white/75' : 'text-slate-400'
                      }`}
                    >
                      {formatTimecode(startMs)}–{formatTimecode(endMs)}
                    </span>
                  </button>
                );
              })}
            </div>
          </div>
        </div>

        {/* 选中镜头的快速解说台词微调区 */}
        {selectedShot && (
          <div className="rounded-2xl bg-slate-50/80 border border-slate-200/70 p-4 space-y-3">
            <div className="flex items-center justify-between gap-2 flex-wrap">
              <div className="inline-flex items-center gap-2 text-xs font-semibold text-slate-800">
                <Pencil className="w-3.5 h-3.5 text-indigo-500" />
                快速修改第 {selectedShot.shot_index} 镜解说台词
                <span className="inline-flex items-center gap-1 font-normal text-[11px] text-slate-500 bg-white px-2 py-0.5 rounded-full border border-slate-200/70">
                  <Subtitles className="w-3 h-3 text-sky-500" />
                  自动切分 {subtitles.length} 条短字幕
                </span>
              </div>

              <div className="flex items-center gap-3">
                <select
                  value={selectedShot.camera_motion}
                  onChange={(e) =>
                    onUpdateField(selectedShot.id, 'camera_motion', e.target.value)
                  }
                  aria-label="运镜方式"
                  className="text-xs text-slate-600 bg-white border border-slate-200 rounded-lg px-2 py-1 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 cursor-pointer"
                >
                  {CAMERA_MOTION_OPTIONS.map((opt) => (
                    <option key={opt.value} value={opt.value}>
                      运镜：{opt.shortLabel}
                    </option>
                  ))}
                </select>

                <span
                  className={`text-xs tabular-nums ${
                    activeValidation?.hasNarrationError
                      ? 'text-rose-600 font-semibold'
                      : 'text-slate-400'
                  }`}
                >
                  {narrationLen} / {MAX_NARRATION_LENGTH} 字
                </span>
              </div>
            </div>

            <textarea
              rows={3}
              value={selectedShot.narration_text}
              onChange={(e) =>
                onUpdateField(selectedShot.id, 'narration_text', e.target.value)
              }
              placeholder="修改解说台词后将自动重新切分短字幕、更新该镜时长，并仅重渲染当前镜头..."
              className={`w-full rounded-xl px-3.5 py-2.5 text-xs sm:text-[13px] leading-relaxed bg-white resize-y transition focus:outline-none focus:ring-2 ${
                activeValidation?.hasNarrationError
                  ? 'ring-1 ring-rose-300 text-rose-900 focus:ring-rose-500/25'
                  : 'border border-slate-200 text-slate-800 focus:border-indigo-400 focus:ring-indigo-500/20'
              }`}
            />

            {activeValidation?.hasNarrationError ? (
              <p className="flex items-center gap-1 text-xs text-rose-600">
                <AlertCircle className="w-3.5 h-3.5 shrink-0" />
                {narrationLen > MAX_NARRATION_LENGTH
                  ? `台词超出 ${narrationLen - MAX_NARRATION_LENGTH} 字（上限 ${MAX_NARRATION_LENGTH} 字），建议拆分成两镜`
                  : '解说台词不能为空'}
              </p>
            ) : (
              <p className="text-[11px] text-slate-400">
                修改当前幕台词后，上方短字幕将实时重新切分轮播，且仅重渲染该镜头，其余镜头自动复用。
              </p>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
