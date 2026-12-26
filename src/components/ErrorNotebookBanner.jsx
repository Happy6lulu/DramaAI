import React from 'react';
import { AlertCircle } from 'lucide-react';

export default function ErrorNotebookBanner({ shots, issues, onSelect }) {
  const invalid = shots.filter((shot) => issues[shot.id].length);
  if (!invalid.length) return null;

  return (
    <section className="rounded-2xl bg-rose-50/85 border border-rose-200/80 px-5 py-4">
      <h2 className="flex items-center gap-2 text-sm font-semibold text-rose-900">
        <AlertCircle className="w-4 h-4" />错题本 · {invalid.length} 镜待修复
      </h2>
      <div className="mt-3 flex flex-wrap gap-2">
        {invalid.map((shot) => (
          <button key={shot.id} type="button" onClick={() => onSelect(shot.id)}
            className="rounded-xl bg-white/90 hover:bg-white px-3 py-1.5 text-left text-xs text-rose-700 shadow-2xs">
            第 {shot.shot_index} 镜 · ID {shot.id} · {issues[shot.id].map(({ reason }) => reason).join('；')}
          </button>
        ))}
      </div>
    </section>
  );
}
