import React from 'react';
import { Sparkles, ArrowRight, Loader2, BookOpen } from 'lucide-react';
import { INITIAL_PROJECT } from '../data/mockData';

export default function StepInputNovel({
  projectTitle,
  novelText,
  styleAnchor,
  characterAnchor,
  onTitleChange,
  onNovelTextChange,
  onStyleAnchorChange,
  onCharacterAnchorChange,
  onGenerateAndNext,
  isGenerating,
}) {
  const actualCharCount = novelText.replace(/\s+/g, '').length;
  const isPresetChapter =
    novelText.trim() === INITIAL_PROJECT.novel_text.trim();

  const wordCountLabel = isPresetChapter
    ? `约 ${INITIAL_PROJECT.simulated_chapter_words.toLocaleString()} 字（长篇章节示例）`
    : `${actualCharCount.toLocaleString()} 字`;

  return (
    <div className="max-w-2xl mx-auto w-full py-6 sm:py-10 px-4">
      <div className="text-center mb-8">
        <h1 className="text-2xl font-bold text-slate-900 tracking-tight">
          导入长篇小说章节，一键生成动态漫解说
        </h1>
        <p className="text-sm text-slate-500 mt-2">
          系统将自动提炼核心剧情，生成约 5~6 分钟、6~8 幕解说视频
        </p>
      </div>

      {/* 居中单栏大卡片，留白充足 */}
      <div className="bg-white rounded-2xl border border-slate-200/80 shadow-xs p-6 sm:p-8 space-y-6">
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
            value={projectTitle}
            onChange={(e) => onTitleChange(e.target.value)}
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
              {wordCountLabel}
            </span>
          </div>
          <textarea
            id="novel-text-input"
            rows={8}
            value={novelText}
            onChange={(e) => onNovelTextChange(e.target.value)}
            placeholder="粘贴几千至上万字的长篇小说章节内容..."
            className="w-full rounded-xl border border-slate-200 bg-slate-50/50 hover:bg-white focus:bg-white px-4 py-3 text-sm leading-relaxed text-slate-800 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 focus:border-indigo-400 resize-y transition"
          />
          <p className="text-xs text-slate-400">
            系统将自动提炼核心剧情，生成约 5~6 分钟、6~8 幕解说视频，并按每幕语速自动切分短字幕。
          </p>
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
              value={styleAnchor}
              onChange={(e) => onStyleAnchorChange(e.target.value)}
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
              value={characterAnchor}
              onChange={(e) => onCharacterAnchorChange(e.target.value)}
              placeholder="描述主角发型、服饰与核心特征，保持多幕形象一致..."
              className="w-full rounded-xl border border-slate-200 bg-slate-50/50 hover:bg-white focus:bg-white px-3.5 py-2.5 text-xs leading-relaxed text-slate-700 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 focus:border-indigo-400 resize-none transition"
            />
          </div>
        </div>

        {/* 主按钮 */}
        <div className="pt-2">
          <button
            type="button"
            onClick={onGenerateAndNext}
            disabled={isGenerating || actualCharCount === 0}
            className="w-full inline-flex items-center justify-center gap-2 px-6 py-3.5 rounded-xl text-sm font-semibold text-white bg-indigo-600 hover:bg-indigo-700 disabled:bg-slate-300 disabled:cursor-not-allowed shadow-xs transition cursor-pointer"
          >
            {isGenerating ? (
              <>
                <Loader2 className="w-4 h-4 animate-spin" />
                正在提炼剧情并拆分 6 幕分镜...
              </>
            ) : (
              <>
                <Sparkles className="w-4 h-4" />
                生成分镜并进入下一步
                <ArrowRight className="w-4 h-4" />
              </>
            )}
          </button>
        </div>
      </div>
    </div>
  );
}
