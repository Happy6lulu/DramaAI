import React from 'react';
import {
  AlertTriangle,
  RotateCw,
  Plus,
  ArrowLeft,
  ArrowRight,
  Loader2,
  Sparkles,
} from 'lucide-react';
import ErrorNotebookBanner from './ErrorNotebookBanner';
import ShotCard from './ShotCard';
import {
  formatDurationChinese,
  formatDurationSec,
  splitNarrationToSubtitles,
  validateShot,
} from '../utils/validation';

export default function StepConfirmStoryboard({
  shots,
  selectedShotId,
  isGenerating,
  onSelectShot,
  onUpdateField,
  onRepairShot,
  onRepairAllErrors,
  onRerunShot,
  onDeleteShot,
  onAddShot,
  onResetDemo,
  onSimulateValidationError,
  onPrevStep,
  onGenerateAndPreview,
  shotCardRefs,
}) {
  const errorItems = shots
    .map((shot) => ({ shot, validation: validateShot(shot) }))
    .filter((item) => !item.validation.isValid);

  const validShotIndexes = shots
    .filter((shot) => validateShot(shot).isValid)
    .map((shot) => shot.shot_index);

  const totalDurationMs = shots.reduce(
    (sum, s) => sum + (s.audio_duration_ms || 0),
    0
  );
  const totalSubtitles = shots.reduce(
    (sum, s) => sum + splitNarrationToSubtitles(s.narration_text).length,
    0
  );
  const hasErrors = errorItems.length > 0;

  return (
    <div className="max-w-3xl mx-auto w-full py-6 sm:py-8 px-4 space-y-5">
      {/* 顶部标题与低调辅助操作 */}
      <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-3">
        <div>
          <h1 className="text-xl font-bold text-slate-900 tracking-tight">
            确认分镜
          </h1>
          <p className="text-xs text-slate-500 mt-1 tabular-nums">
            共 {shots.length} 幕 · 预计成片时长 {formatDurationChinese(totalDurationMs)}（
            {formatDurationSec(totalDurationMs)}）· 自动切分 {totalSubtitles} 条短字幕
          </p>
        </div>

        {/* 右上角不太抢眼的演示与重置按钮 */}
        <div className="flex items-center gap-1.5 flex-wrap">
          <button
            type="button"
            onClick={onSimulateValidationError}
            disabled={isGenerating || shots.length < 4}
            className="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg text-xs font-medium text-slate-500 hover:text-amber-700 hover:bg-amber-50/80 disabled:opacity-40 transition cursor-pointer"
          >
            <AlertTriangle className="w-3.5 h-3.5" />
            模拟校验报错
          </button>

          <button
            type="button"
            onClick={onResetDemo}
            disabled={isGenerating}
            className="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg text-xs font-medium text-slate-500 hover:text-slate-800 hover:bg-slate-100 disabled:opacity-40 transition cursor-pointer"
          >
            <RotateCw className="w-3.5 h-3.5" />
            重置示例
          </button>

          <button
            type="button"
            onClick={onAddShot}
            disabled={isGenerating}
            className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg text-xs font-medium text-slate-500 hover:text-indigo-700 hover:bg-indigo-50/80 disabled:opacity-40 transition cursor-pointer"
          >
            <Plus className="w-3.5 h-3.5" />
            新增
          </button>
        </div>
      </div>

      {/* 报错时顶部弹出简洁错题本横幅 */}
      <ErrorNotebookBanner
        errorItems={errorItems}
        validShotIndexes={validShotIndexes}
        onRepairAllErrors={onRepairAllErrors}
        onSelectShot={onSelectShot}
        isGenerating={isGenerating}
      />

      {/* 极简分镜卡片列表 */}
      {shots.length === 0 ? (
        <div className="bg-white rounded-2xl border border-dashed border-slate-300 p-12 text-center">
          <p className="text-sm font-medium text-slate-600">当前暂无分镜</p>
          <p className="text-xs text-slate-400 mt-1">
            可点击右上角“重置示例”或返回上一步重新生成分镜。
          </p>
        </div>
      ) : (
        <div className="space-y-4">
          {shots.map((shot) => (
            <ShotCard
              key={shot.id}
              shot={shot}
              isSelected={shot.id === selectedShotId}
              isGenerating={isGenerating}
              onSelect={onSelectShot}
              onUpdateField={onUpdateField}
              onRepairShot={onRepairShot}
              onRerunShot={onRerunShot}
              onDeleteShot={onDeleteShot}
              cardRef={(el) => {
                if (el) {
                  shotCardRefs.current[shot.id] = el;
                } else {
                  delete shotCardRefs.current[shot.id];
                }
              }}
            />
          ))}
        </div>
      )}

      {/* 底部步骤导航按钮 */}
      <div className="pt-4 pb-6 flex items-center justify-between gap-4 border-t border-slate-200/70">
        <button
          type="button"
          onClick={onPrevStep}
          disabled={isGenerating}
          className="inline-flex items-center gap-1.5 px-4 py-2.5 rounded-xl text-sm font-medium text-slate-600 bg-white hover:bg-slate-100 border border-slate-200/90 disabled:opacity-50 transition cursor-pointer"
        >
          <ArrowLeft className="w-4 h-4" />
          上一步
        </button>

        <button
          type="button"
          onClick={onGenerateAndPreview}
          disabled={isGenerating || hasErrors || shots.length === 0}
          title={hasErrors ? '请先修复异常分镜后再生成成片' : '生成成片并进入预览'}
          className="inline-flex items-center gap-2 px-6 py-2.5 rounded-xl text-sm font-semibold text-white bg-indigo-600 hover:bg-indigo-700 disabled:bg-slate-300 disabled:cursor-not-allowed shadow-xs transition cursor-pointer"
        >
          {isGenerating ? (
            <>
              <Loader2 className="w-4 h-4 animate-spin" />
              正在合成成片...
            </>
          ) : (
            <>
              <Sparkles className="w-4 h-4" />
              生成成片并预览
              <ArrowRight className="w-4 h-4" />
            </>
          )}
        </button>
      </div>
    </div>
  );
}
