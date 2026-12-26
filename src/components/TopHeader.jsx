import React from 'react';
import { Clapperboard, Check, ChevronRight, Loader2 } from 'lucide-react';

const STEPS = [
  { id: 1, num: '1', label: '输入小说' },
  { id: 2, num: '2', label: '确认分镜' },
  { id: 3, num: '3', label: '预览成片' },
];

export default function TopHeader({
  currentStep,
  onStepChange,
  errorCount,
  isGenerating,
  hasShots,
  hasDrafts,
}) {
  return (
    <header className="sticky top-0 z-30 h-16 bg-white/90 backdrop-blur-md border-b border-slate-200/80 px-4 sm:px-6">
      <div className="max-w-5xl mx-auto h-full flex items-center justify-between gap-4">
        {/* 左侧极简品牌 */}
        <button
          type="button"
          disabled={isGenerating}
          onClick={() => onStepChange(1)}
          className="flex items-center gap-2.5 shrink-0 cursor-pointer group"
        >
          <div className="w-8 h-8 rounded-xl bg-indigo-600 text-white flex items-center justify-center shadow-xs group-hover:bg-indigo-700 transition">
            <Clapperboard className="w-4 h-4" />
          </div>
          <span className="font-bold text-slate-900 tracking-tight text-base">
            DramaGenAI
          </span>
        </button>

        {/* 居中 3 步进度条（支持点击切换） */}
        <nav
          aria-label="创作流程步骤"
          className="flex items-center gap-1 sm:gap-2"
        >
          {STEPS.map((step, index) => {
            const isActive = currentStep === step.id;
            const isCompleted = currentStep > step.id;
            const hasStepError = step.id === 2 && errorCount > 0;

            return (
              <React.Fragment key={step.id}>
                <button
                  type="button"
                  disabled={isGenerating || (step.id > 1 && !hasShots) || (step.id === 3 && hasDrafts)}
                  aria-current={isActive ? 'step' : undefined}
                  onClick={() => onStepChange(step.id)}
                  className={`relative inline-flex items-center gap-2 px-3 py-1.5 rounded-full text-xs sm:text-sm font-medium transition cursor-pointer disabled:opacity-50 ${
                    isActive
                      ? 'bg-indigo-50 text-indigo-700'
                      : 'text-slate-500 hover:text-slate-900 hover:bg-slate-100/80'
                  }`}
                >
                  <span
                    className={`w-5 h-5 rounded-full flex items-center justify-center text-[11px] font-semibold transition ${
                      hasStepError
                        ? 'bg-rose-500 text-white'
                        : isActive
                        ? 'bg-indigo-600 text-white'
                        : isCompleted
                        ? 'bg-emerald-500 text-white'
                        : 'bg-slate-200 text-slate-600'
                    }`}
                  >
                    {isCompleted && !hasStepError ? (
                      <Check className="w-3 h-3 stroke-[2.5]" />
                    ) : (
                      step.num
                    )}
                  </span>
                  <span className="hidden xs:inline sm:inline">
                    {step.label}
                  </span>
                  {hasStepError && (
                    <span className="w-1.5 h-1.5 rounded-full bg-rose-500" />
                  )}
                </button>

                {index < STEPS.length - 1 && (
                  <ChevronRight className="w-4 h-4 text-slate-300 shrink-0" />
                )}
              </React.Fragment>
            );
          })}
        </nav>

        {/* 右侧极简状态占位（保持视觉平衡） */}
        <div className="w-24 sm:w-28 flex justify-end shrink-0">
          {isGenerating ? (
            <span className="inline-flex items-center gap-1.5 text-xs font-medium text-indigo-600">
              <Loader2 className="w-3.5 h-3.5 animate-spin" />
              处理中
            </span>
          ) : errorCount > 0 ? (
            <button
              type="button"
              onClick={() => onStepChange(2)}
              className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-medium bg-rose-50 text-rose-600 hover:bg-rose-100 transition cursor-pointer"
            >
              <span className="w-1.5 h-1.5 rounded-full bg-rose-500" />
              {errorCount} 处待修复
            </button>
          ) : (
            <span className="text-xs text-slate-400 hidden sm:inline">
              步骤 {currentStep} / 3
            </span>
          )}
        </div>
      </div>
    </header>
  );
}
