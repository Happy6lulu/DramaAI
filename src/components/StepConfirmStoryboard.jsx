import React from 'react';
import { ArrowLeft, ArrowRight, Sparkles } from 'lucide-react';
import ErrorNotebookBanner from './ErrorNotebookBanner';
import ShotCard from './ShotCard';

export default function StepConfirmStoryboard({
  project, selectedId, onSelect, issues, drafts, onEdit, onSave, onRepair,
  anchors, onAnchorChange, onSaveAnchors, hasAnchorDraft, hasDrafts, disabled, onPrevStep, onGenerate,
}) {
  const { shots } = project;
  const hasErrors = shots.some((shot) => issues[shot.id].length);
  const selectError = (id) => {
    onSelect(id);
    document.getElementById(`shot-${id}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  };

  return (
    <div className="max-w-3xl mx-auto w-full py-6 sm:py-8 px-4 space-y-5">
      <div>
        <h1 className="text-xl font-bold text-slate-900 tracking-tight">确认分镜</h1>
        <p className="text-xs text-slate-500 mt-1 break-words">
          {project.title} · 项目 ID {project.id} · 共 {shots.length} 幕 · {project.status}
        </p>
      </div>

      <form onSubmit={(event) => { event.preventDefault(); onSaveAnchors(); }}>
        <fieldset disabled={disabled} className="rounded-2xl border border-slate-200/80 bg-white p-5 shadow-xs space-y-3">
          <h2 className="text-sm font-semibold text-slate-800">项目锚点</h2>
          <div className="grid gap-3 sm:grid-cols-2">
            {[['style_anchor', '画风描述'], ['character_anchor', '主角外貌描述']].map(([field, label]) => (
              <label key={field} className="block space-y-1 text-xs font-medium text-slate-600">
                <span>{label}</span>
                <textarea rows={2} value={anchors[field]} onChange={(event) => onAnchorChange(field, event.target.value)}
                  className="w-full rounded-xl bg-slate-50 px-3 py-2 text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500/25" />
              </label>
            ))}
          </div>
          <div className="flex flex-wrap items-center justify-between gap-2">
            <p className="text-xs text-slate-500">更新锚点后，全部镜头的图片和视频需要重新生成。</p>
            <button type="submit" disabled={!hasAnchorDraft}
              className="rounded-lg bg-indigo-50 px-3 py-1.5 text-xs font-medium text-indigo-700 hover:bg-indigo-100 disabled:opacity-50">
              保存锚点
            </button>
          </div>
        </fieldset>
      </form>
      <ErrorNotebookBanner shots={shots} issues={issues} onSelect={selectError} />
      <div className="space-y-4">
        {shots.map((shot) => (
          <ShotCard key={shot.id} shot={shot} draft={drafts[shot.id]} issues={issues[shot.id]}
            isSelected={selectedId === shot.id} disabled={disabled} onSelect={onSelect}
            onEdit={onEdit} onSave={onSave} onRepair={onRepair} />
        ))}
      </div>

      <div className="space-y-2 border-t border-slate-200/70 pt-4">
        {hasDrafts && <p className="text-right text-xs text-indigo-700">请先保存分镜和锚点修改。</p>}
        <div className="flex items-center justify-between gap-4">
          <button type="button" disabled={disabled} onClick={onPrevStep}
            className="inline-flex items-center gap-1.5 px-4 py-2.5 rounded-xl text-sm font-medium text-slate-600 bg-white hover:bg-slate-100 border border-slate-200/90 disabled:opacity-50">
            <ArrowLeft className="w-4 h-4" />上一步
          </button>
          <button type="button" onClick={onGenerate} disabled={disabled || hasErrors || hasDrafts || !shots.length}
            className="inline-flex items-center gap-2 px-6 py-2.5 rounded-xl text-sm font-semibold text-white bg-indigo-600 hover:bg-indigo-700 disabled:bg-slate-300 shadow-xs">
            <Sparkles className="w-4 h-4" />生成成片并预览<ArrowRight className="w-4 h-4" />
          </button>
        </div>
      </div>
    </div>
  );
}
