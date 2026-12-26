import React from 'react';
import { Sparkles, ArrowRight, Loader2, BookOpen } from 'lucide-react';

export default function StepInputNovel({
  form,
  onChange,
  projectId,
  onProjectIdChange,
  onLoad,
  onGenerateAndNext,
  isGenerating,
  resume,
}) {
  const wordCount = form.novel_text.replace(/\s+/g, '').length;
  const canSubmit = Object.values(form).every((value) => value.trim());

  return (
    <div className="max-w-2xl mx-auto w-full py-6 sm:py-10 px-4">
      <div className="text-center mb-8">
        <h1 className="text-2xl font-bold text-slate-900 tracking-tight">
          导入长篇小说章节，一键生成动态漫解说
        </h1>
        <p className="text-sm text-slate-500 mt-2">
          从小说正文提炼分镜，确认台词和画面后生成竖屏视频
        </p>
      </div>

      {/* 居中单栏大卡片，留白充足 */}
      <form onSubmit={(event) => { event.preventDefault(); onGenerateAndNext(); }}>
      <fieldset disabled={isGenerating} className="bg-white rounded-2xl border border-slate-200/80 shadow-xs p-6 sm:p-8 space-y-6">
        {/* 项目标题 */}
        <div className="space-y-2">
          <label
            htmlFor="project-title-input"
            className="block text-sm font-medium text-slate-700"
          >
            项目标题
          </label>
          <input
            id="project-title-input"
            type="text"
            value={form.title}
            maxLength={255}
            onChange={(e) => onChange('title', e.target.value)}
            placeholder="例如：《青玉女帝归来》第一集：雨夜退婚，残魂觉醒"
            className="w-full rounded-xl border border-slate-200 bg-slate-50/50 hover:bg-white focus:bg-white px-4 py-2.5 text-sm text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 focus:border-indigo-400 transition"
          />
        </div>

        {/* 长篇小说章节输入框 */}
        <div className="space-y-2">
          <div className="flex items-center justify-between gap-2 flex-wrap">
            <label
              htmlFor="novel-text-input"
              className="inline-flex items-center gap-1.5 text-sm font-medium text-slate-700"
            >
              <BookOpen className="w-4 h-4 text-indigo-500" />
              小说章节正文
            </label>
            <span className="text-xs font-medium text-slate-500 bg-slate-100 px-2.5 py-0.5 rounded-full tabular-nums">
              {wordCount.toLocaleString()} 字
            </span>
          </div>
          <textarea
            id="novel-text-input"
            rows={8}
            value={form.novel_text}
            onChange={(e) => onChange('novel_text', e.target.value)}
            placeholder="粘贴几千至上万字的长篇小说章节内容..."
            className="w-full rounded-xl border border-slate-200 bg-slate-50/50 hover:bg-white focus:bg-white px-4 py-3 text-sm leading-relaxed text-slate-800 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 focus:border-indigo-400 resize-y transition"
          />
        </div>

        {/* 画风描述 & 主角外貌描述 */}
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-5">
          <div className="space-y-2">
            <label
              htmlFor="style-desc-input"
              className="block text-sm font-medium text-slate-700"
            >
              画风描述
            </label>
            <textarea
              id="style-desc-input"
              rows={4}
              value={form.style_anchor}
              onChange={(e) => onChange('style_anchor', e.target.value)}
              placeholder="描述整体画面风格、光影与色彩氛围..."
              className="w-full rounded-xl border border-slate-200 bg-slate-50/50 hover:bg-white focus:bg-white px-3.5 py-2.5 text-xs leading-relaxed text-slate-700 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 focus:border-indigo-400 resize-none transition"
            />
          </div>

          <div className="space-y-2">
            <label
              htmlFor="character-desc-input"
              className="block text-sm font-medium text-slate-700"
            >
              主角外貌描述
            </label>
            <textarea
              id="character-desc-input"
              rows={4}
              value={form.character_anchor}
              onChange={(e) => onChange('character_anchor', e.target.value)}
              placeholder="描述主角发型、服饰与核心特征，保持多幕形象一致..."
              className="w-full rounded-xl border border-slate-200 bg-slate-50/50 hover:bg-white focus:bg-white px-3.5 py-2.5 text-xs leading-relaxed text-slate-700 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 focus:border-indigo-400 resize-none transition"
            />
          </div>
        </div>

        {/* 主按钮 */}
        <div className="pt-2">
          <button
            type="submit"
            disabled={!resume && !canSubmit}
            className="w-full inline-flex items-center justify-center gap-2 px-6 py-3.5 rounded-xl text-sm font-semibold text-white bg-indigo-600 hover:bg-indigo-700 disabled:bg-slate-300 disabled:cursor-not-allowed shadow-xs transition cursor-pointer"
          >
            {isGenerating ? (
              <>
                <Loader2 className="w-4 h-4 animate-spin" />
                处理中…
              </>
            ) : (
              <>
                <Sparkles className="w-4 h-4" />
                {resume ? '继续审查现有分镜' : '生成分镜并进入下一步'}
                <ArrowRight className="w-4 h-4" />
              </>
            )}
          </button>
        </div>
      </fieldset>
      </form>
      <form onSubmit={(event) => { event.preventDefault(); onLoad(); }}
        className="mt-4 flex flex-wrap items-end gap-2 rounded-xl border border-slate-200 bg-white p-4">
        <label className="flex-1 min-w-36 space-y-1 text-xs font-medium text-slate-700">
          <span>已有项目 ID</span>
          <input value={projectId} onChange={(event) => onProjectIdChange(event.target.value)}
            type="text" inputMode="numeric" pattern="[1-9][0-9]*" disabled={isGenerating}
            placeholder="输入项目 ID"
            className="block w-full rounded-lg border border-slate-200 px-3 py-2 font-mono text-sm" />
        </label>
        <button type="submit" disabled={isGenerating || !/^[1-9]\d*$/.test(projectId.trim())}
          className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2 text-sm text-slate-700 disabled:opacity-50">
          加载项目
        </button>
      </form>
    </div>
  );
}
