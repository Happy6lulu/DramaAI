import React from 'react';
import { AlertCircle, Wand2 } from 'lucide-react';

export default function ErrorNotebookBanner({
  errorItems,
  validShotIndexes,
  onRepairAllErrors,
  onSelectShot,
  isGenerating,
}) {
  if (!errorItems || errorItems.length === 0) return null;

  return (
    <div className="rounded-2xl bg-rose-50/85 border border-rose-200/80 px-5 py-4">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        <div className="flex items-start gap-3">
          <div className="w-8 h-8 rounded-full bg-rose-100 text-rose-600 flex items-center justify-center shrink-0 mt-0.5">
            <AlertCircle className="w-4 h-4" />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <h3 className="text-sm font-semibold text-rose-900">
                错题本 · 发现 {errorItems.length} 处异常
              </h3>
            </div>
            <p className="text-xs text-rose-700/90 mt-0.5">
              定向修复仅重写异常分镜
              {validShotIndexes.length > 0 &&
                `，第 ${validShotIndexes.join('、')} 镜保持原样并自动复用`}
              。
            </p>
          </div>
        </div>

        <button
          type="button"
          onClick={onRepairAllErrors}
          disabled={isGenerating}
          className="inline-flex items-center justify-center gap-1.5 px-4 py-2 rounded-xl text-xs font-semibold text-white bg-rose-600 hover:bg-rose-700 disabled:opacity-50 shadow-2xs transition shrink-0 cursor-pointer"
        >
          <Wand2 className="w-3.5 h-3.5" />
          定向修复异常镜头
        </button>
      </div>

      {/* 简洁报错条目 */}
      <div className="mt-3 pt-3 border-t border-rose-200/60 flex flex-wrap gap-2">
        {errorItems.map(({ shot, validation }) => (
          <button
            key={shot.id}
            type="button"
            onClick={() => onSelectShot(shot.id)}
            className="inline-flex items-center gap-2 rounded-xl bg-white/90 hover:bg-white px-3 py-1.5 text-xs text-slate-700 transition cursor-pointer shadow-2xs"
          >
            <span className="font-semibold text-rose-600">
              第 {shot.shot_index} 镜
            </span>
            <span className="text-slate-500">
              {validation.errors
                .map((e) =>
                  e.code === 'IMAGE_PROMPT_MISSING' ? '缺少画面描述' : e.message
                )
                .join('；')}
            </span>
          </button>
        ))}
      </div>
    </div>
  );
}
