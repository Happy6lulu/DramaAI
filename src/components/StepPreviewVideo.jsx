import React, { useState } from 'react';
import { ArrowLeft, Download, Film, RefreshCw, RotateCcw, Sparkles } from 'lucide-react';
import ErrorNotebookBanner from './ErrorNotebookBanner';
import { formatDuration, isMock, statusMeta } from '../utils/storyboard';

const SECONDARY = 'inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-xs font-medium text-slate-700 hover:bg-slate-100 disabled:opacity-50';
const PANEL = 'rounded-2xl border border-slate-200/80 bg-white p-5 sm:p-6 shadow-xs';

function Media({ label, url, kind, final = false }) {
  const [broken, setBroken] = useState(false);
  let content;
  if (!url || isMock(url) || broken) {
    const message = broken ? `${label}加载失败` : !url ? `${label}待生成` : final ? 'Mock 成片已完成' : `Mock ${label}`;
    content = <div className={`flex items-center justify-center gap-2 rounded-xl bg-slate-100 p-4 text-center text-xs text-slate-600 ${final ? 'aspect-[9/16] bg-slate-900 text-white' : 'min-h-16'}`}>
      <Film className="h-4 w-4 shrink-0" />{message}
    </div>;
  } else if (kind === 'audio') {
    content = <audio controls preload="none" src={url} aria-label={label} onError={() => setBroken(true)} className="w-full" />;
  } else if (kind === 'image') {
    content = <img src={url} alt={label} loading="lazy" onError={() => setBroken(true)}
      className="max-h-64 w-full rounded-xl bg-slate-100 object-contain" />;
  } else {
    content = <video controls playsInline preload="metadata" src={url} aria-label={label} onError={() => setBroken(true)}
      className={`w-full rounded-xl bg-slate-900 object-contain ${final ? 'aspect-[9/16]' : 'max-h-64'}`} />;
  }
  return <div className="min-w-0">{content}</div>;
}

function Metrics({ rows, lastRun, error }) {
  return (
    <section className={`${PANEL} space-y-3`}>
      <div className="flex items-center justify-between gap-2 flex-wrap">
        <h2 className="text-sm font-semibold text-slate-900">复用与耗时账本</h2>
        {lastRun && <p className="text-xs font-medium tabular-nums text-indigo-700">
          本轮执行 {lastRun.executed_steps} 步 · 复用 {lastRun.reused_steps} 步
        </p>}
      </div>
      {error && <p role="alert" className="text-xs text-rose-700">账本刷新失败。{error}</p>}
      {rows.length ? (
        <div className="overflow-x-auto">
          <table className="w-full whitespace-nowrap text-left text-xs tabular-nums">
            <thead className="border-b border-slate-200 text-slate-500">
              <tr>{['步骤', '执行次数', '复用次数', '失败次数', '总耗时', '复用率'].map((heading) =>
                <th scope="col" key={heading} className="px-2 py-2">{heading}</th>)}</tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {rows.map((row) => <tr key={row.step_type}>
                <th scope="row" className="px-2 py-2 text-left font-mono font-medium text-slate-800">{row.step_type}</th>
                <td className="px-2 py-2">{row.executed_count}</td>
                <td className="px-2 py-2">{row.reused_count}</td>
                <td className="px-2 py-2">{row.failed_count}</td>
                <td className="px-2 py-2">{row.total_cost_ms.toLocaleString()} ms</td>
                <td className="px-2 py-2">{(row.reuse_rate * 100).toFixed(1)}%</td>
              </tr>)}
            </tbody>
          </table>
        </div>
      ) : !error && <p className="text-xs text-slate-500">暂无步骤记录。</p>}
    </section>
  );
}

export default function StepPreviewVideo({
  project, selectedShot, onSelect, issues, logs, metrics, metricsError, lastRun, progress, disabled,
  hasDrafts, onRefresh, onGenerate, onRetry, onPrevStep,
}) {
  const { shots, final_video_url: finalUrl } = project;
  const invalid = shots.some((shot) => issues[shot.id].length);
  const canGenerate = !disabled && !invalid && !hasDrafts && shots.length > 0;
  const failedShots = shots.filter((shot) => shot.status === 'FAILED');
  const steps = progress?.steps ?? [];
  const activeStep = steps[progress?.completed_steps];
  const activeShot = shots.find((shot) => shot.id === activeStep?.shot_id);
  const recentConcat = logs.find((log) => log.step_type === 'FFMPEG_CONCAT');
  const concatError = !finalUrl && (lastRun?.concat_error ||
    (project.status === 'FAILED' && !failedShots.length && recentConcat?.status === 'FAILED' && recentConcat.error_msg));
  const media = selectedShot ? [
    ['配音', selectedShot.audio_url, 'audio'],
    ['图片', selectedShot.image_url, 'image'],
    ['单镜视频', selectedShot.video_url, 'video'],
  ] : [];

  return (
    <div className="max-w-3xl mx-auto w-full py-6 sm:py-8 px-4 space-y-5">
      <div className="flex items-center justify-between gap-3 flex-wrap">
        <div>
          <h1 className="text-xl font-bold text-slate-900 tracking-tight">预览成片</h1>
          <p className="mt-1 text-xs text-slate-500 break-words">{project.title} · 项目 ID {project.id} · {project.status}</p>
        </div>
        <div className="flex gap-2 flex-wrap">
          <button type="button" className={SECONDARY} disabled={disabled} onClick={onPrevStep}>
            <ArrowLeft className="w-3.5 h-3.5" />返回调整分镜
          </button>
          <button type="button" className={SECONDARY} disabled={disabled} onClick={onRefresh}>
            <RefreshCw className="w-3.5 h-3.5" />刷新状态
          </button>
          <button type="button" disabled={!canGenerate} onClick={onGenerate}
            className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3 py-2 text-xs font-semibold text-white hover:bg-indigo-700 disabled:bg-slate-300">
            <Sparkles className="w-3.5 h-3.5" />{finalUrl ? '重新生成' : '生成成片'}
          </button>
        </div>
      </div>

      <ErrorNotebookBanner shots={shots} issues={issues} onSelect={onSelect} />
      {progress && <section className={`${PANEL} space-y-2`} aria-label="生成进度">
        <div className="flex justify-between gap-2 text-xs text-slate-700">
          <span>{activeStep ? `${activeShot ? `第 ${activeShot.shot_index} 镜 · ` : ''}${activeStep.step_type} · ${activeStep.status}`
            : '生成任务已完成'}</span>
          <span>{progress.completed_steps} / {progress.total_steps} · {progress.percent}%</span>
        </div>
        <progress className="w-full accent-indigo-600" value={progress.percent} max={100} aria-label="已完成步骤百分比" />
      </section>}
      {concatError && <p role="alert" className="rounded-xl border border-rose-200 bg-rose-50 p-3 text-sm text-rose-800">成片拼接失败 · {concatError}</p>}
      <section className={PANEL}>
        <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
          <h2 className="text-sm font-semibold text-slate-900">最终成片</h2>
          <span className="text-xs tabular-nums text-slate-600">总时长 {formatDuration(finalUrl ? project.total_duration_ms : null)}</span>
        </div>
        <div className="mx-auto w-full max-w-[264px]">
          <Media key={finalUrl} url={finalUrl} label="成片" kind="video" final />
        </div>
        {finalUrl && !isMock(finalUrl) && <a href={finalUrl} download className={`${SECONDARY} mt-4`}>
          <Download className="w-3.5 h-3.5" />下载成片
        </a>}
      </section>

      <section className={`${PANEL} space-y-4`}>
        <h2 className="text-sm font-semibold text-slate-900">镜头预览 · {shots.length} 幕</h2>
        <div className="flex flex-wrap gap-2 rounded-xl bg-slate-50 p-2">
          {shots.map((shot) => (
            <button key={shot.id} type="button" onClick={() => onSelect(shot.id)}
              aria-pressed={shot.id === selectedShot?.id}
              className={`rounded-lg border px-2.5 py-1.5 text-xs font-medium ${shot.id === selectedShot?.id
                ? 'border-indigo-600 bg-indigo-600 text-white' : statusMeta(shot.status).badgeClass}`}>
              第 {shot.shot_index} 镜 · {statusMeta(shot.status).zh}
              {activeStep?.shot_id === shot.id && ` · ${activeStep.step_type}`}
            </button>
          ))}
        </div>
        {failedShots.map((shot) => {
          const failure = lastRun?.failed_shots.find((item) => item.shot_id === shot.id)
            ?? logs.find((log) => log.shot_id === shot.id && log.status === 'FAILED');
          return (
            <div key={shot.id} className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-rose-200 bg-rose-50 p-3 text-xs text-rose-800">
              <p className="break-words">第 {shot.shot_index} 镜 · ID {shot.id} · {failure?.step_type && `${failure.step_type} · `}{failure?.error_msg || '执行失败，请刷新日志或续跑该镜头。'}</p>
              <button type="button" onClick={() => onRetry(shot.id)} disabled={!canGenerate} className={SECONDARY}>
                <RotateCcw className="w-3.5 h-3.5" />续跑第 {shot.shot_index} 镜
              </button>
            </div>
          );
        })}
        {selectedShot && <>
          <p className="text-xs text-slate-600">第 {selectedShot.shot_index} 镜 · 版本 {selectedShot.version} · {selectedShot.status} · 配音 {formatDuration(selectedShot.audio_duration_ms)}</p>
          <div className="grid gap-3 sm:grid-cols-3">
            {media.map(([label, url, kind]) => <div key={kind} className="space-y-2">
              <h3 className="text-xs font-medium text-slate-700">{label}</h3>
              <Media key={`${selectedShot.id}-${url}`} label={label} url={url} kind={kind} />
            </div>)}
          </div>
        </>}
      </section>
      <Metrics rows={metrics} error={metricsError} lastRun={lastRun} />
    </div>
  );
}
