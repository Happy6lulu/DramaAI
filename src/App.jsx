import React, { useRef, useState } from 'react';
import { Loader2, RefreshCw } from 'lucide-react';
import { projects, validationShotIds, waitForGeneration } from './api/projects';
import TopHeader from './components/TopHeader';
import StepInputNovel from './components/StepInputNovel';
import StepConfirmStoryboard from './components/StepConfirmStoryboard';
import StepPreviewVideo from './components/StepPreviewVideo';
import TaskLogDrawer from './components/TaskLogDrawer';
import { anchorsOf, shotFields, shotValidation } from './utils/storyboard';

const EMPTY_FORM = { title: '', novel_text: '', style_anchor: '', character_anchor: '' };

export default function App() {
  const [step, setStep] = useState(1);
  const [form, setForm] = useState(EMPTY_FORM);
  const [projectIdInput, setProjectIdInput] = useState('');
  const [project, setProject] = useState(null);
  const [selectedId, setSelectedId] = useState(null);
  const [drafts, setDrafts] = useState({});
  const [anchorDraft, setAnchorDraft] = useState(null);
  const [validation, setValidation] = useState({});
  const [metrics, setMetrics] = useState([]);
  const [logs, setLogs] = useState([]);
  const [metricsError, setMetricsError] = useState('');
  const [logsError, setLogsError] = useState('');
  const [lastRun, setLastRun] = useState(null);
  const [progress, setProgress] = useState(null);
  const [error, setError] = useState(null);
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState('');
  const active = useRef(false);
  const shots = project?.shots ?? [];
  const rejectedIds = validationShotIds(error ?? {});
  const issues = Object.fromEntries(shots.map((shot) => [
    shot.id, shotValidation(shot, validation[shot.id], rejectedIds.includes(shot.id)),
  ]));
  const errorCount = Object.values(issues).filter((items) => items.length > 0).length;
  const hasDrafts = Object.keys(drafts).length > 0 || anchorDraft !== null;
  const selectedShot = shots.find((shot) => shot.id === selectedId) ?? shots[0];

  function goTo(next) {
    setStep(next);
    window.scrollTo({ top: 0, behavior: 'smooth' });
  }

  function attach(next, newProject = false) {
    setProject(next);
    setProjectIdInput(next.id);
    if (newProject) {
      setForm({ title: next.title, novel_text: next.novel_text, ...anchorsOf(next) });
      setSelectedId(null);
      setDrafts({});
      setAnchorDraft(null);
      setValidation({});
      setLastRun(null);
      setProgress(null);
      setMetrics([]);
      setLogs([]);
      setMetricsError('');
      setLogsError('');
    }
  }

  async function refreshStats(id) {
    const [logResult, metricResult] = await Promise.allSettled([projects.logs(id), projects.metrics(id)]);
    setLogsError(logResult.status === 'rejected' ? logResult.reason.message : '');
    setMetricsError(metricResult.status === 'rejected' ? metricResult.reason.message : '');
    if (logResult.status === 'fulfilled') setLogs(logResult.value);
    if (metricResult.status === 'fulfilled') setMetrics(metricResult.value);
  }

  async function refresh(id) {
    const next = await projects.get(id);
    attach(next);
    await refreshStats(id);
  }

  async function run(label, operation, recoverId = null) {
    if (active.current) return;
    active.current = true;
    setBusy(label);
    setError(null);
    setNotice('');
    try {
      await operation();
    } catch (failure) {
      setError(failure);
      const id = failure.data?.project_id ?? recoverId?.();
      if (id && (failure.status === 422 || failure.outcomeUnknown)) {
        try {
          await refresh(id);
        } catch {
          // Keep the original failure visible and allow a manual refresh.
        }
      }
    } finally {
      setBusy('');
      active.current = false;
    }
  }

  function loadProject() {
    return run('正在加载项目', async () => {
      const next = await projects.get(projectIdInput.trim());
      attach(next, true);
      goTo(next.shots.length ? 2 : 1);
      await refreshStats(next.id);
    });
  }

  function splitNovel() {
    let id = null;
    return run('正在拆解小说', async () => {
      const body = Object.fromEntries(Object.entries(form).map(([key, value]) => [key, value.trim()]));
      let next = project;
      if (!next || next.title !== body.title || next.novel_text !== body.novel_text) {
        next = await projects.create(body);
        attach(next, true);
      }
      id = next.id;
      if (next.style_anchor !== body.style_anchor || next.character_anchor !== body.character_anchor) {
        next = await projects.updateAnchors(id, anchorsOf(body));
        attach(next);
        setAnchorDraft(null);
      }

      if (next.shots.length) {
        goTo(2);
        return;
      }

      const result = await projects.split(id);
      attach({ ...next, status: result.project_status, shots: result.shots });
      setValidation(Object.fromEntries(result.shots.map((shot) => [
        shot.id, { shot, errors: result.remaining_errors.filter((issue) => issue.shot_index === shot.shot_index) },
      ])));
      goTo(2);
      await refreshStats(id);
    }, () => id);
  }

  function updateDraft(shot, field, value) {
    setDrafts((previous) => {
      const next = { ...previous };
      const fields = { ...shotFields(shot), ...next[shot.id], [field]: value };
      if (Object.keys(fields).some((key) => fields[key] !== shot[key])) next[shot.id] = fields;
      else delete next[shot.id];
      return next;
    });
  }

  function saveShot(shot, repair = false) {
    const id = project.id;
    return run(repair ? '正在修复分镜' : '正在保存分镜', async () => {
      const result = repair
        ? await projects.repair(id, shot.id)
        : { shot: await projects.updateShot(id, shot.id, drafts[shot.id]), remaining_errors: [] };
      const updated = result.shot;
      const removed = [
        ['audio_url', '配音和字幕'], ['image_url', '图片'], ['video_url', '单镜视频'],
      ].filter(([key]) => shot[key] && !updated[key]).map(([, label]) => label);
      const invalid = updated.status === 'VALIDATION_ERROR';
      setProject({
        ...project,
        ...(removed.includes('单镜视频') && { final_video_url: null, total_duration_ms: 0 }),
        shots: shots.map((item) => item.id === shot.id ? updated : item),
      });
      setDrafts(({ [shot.id]: saved, ...rest }) => rest);
      setValidation((items) => ({ ...items, [shot.id]: { shot: updated, errors: result.remaining_errors } }));
      setNotice(removed.length
        ? `第 ${shot.shot_index} 镜的${removed.join('、')}已失效，待重新生成。`
        : `第 ${shot.shot_index} 镜${repair ? (invalid ? '仍需修复。' : '已修复，等待生成。') : (invalid ? '已保存，仍需修复。' : '已保存。')}`);
      await refresh(id);
    }, () => id);
  }

  function saveAnchors() {
    const id = project.id;
    return run('正在保存项目锚点', async () => {
      const next = await projects.updateAnchors(id, anchorDraft);
      const changed = Object.keys(anchorDraft).some((key) => project[key] !== next[key]);
      attach(next);
      setForm((previous) => ({ ...previous, ...anchorsOf(next) }));
      setAnchorDraft(null);
      setNotice(changed ? '项目锚点已更新。全部镜头的图片和视频待生成。' : '项目锚点已保存。');
    }, () => id);
  }

  function generate(shotId) {
    const id = project.id;
    goTo(3);
    return run(shotId ? '正在续跑镜头' : '正在生成视频', async () => {
      setLastRun(null);
      setProgress(null);
      const result = shotId ? await projects.retry(id, shotId) : await projects.generate(id);
      if (result.accepted) {
        const completed = await waitForGeneration(id, result.task_id, async (snapshot) => {
          setProgress(snapshot);
          await refresh(id);
        });
        await refresh(id);
        if (completed.status === 'FAILED') throw new Error(completed.error || '媒体生成失败，请查看账本。');
        return;
      }
      setLastRun(result);
      setProject({
        ...project,
        status: result.project_status,
        final_video_url: result.final_video_url,
        total_duration_ms: result.total_duration_ms,
      });
      await refresh(id);
    }, () => id);
  }

  const refreshCurrent = () => run('正在刷新项目', () => refresh(project.id));
  const splitErrors = error?.data?.remaining_errors ?? [];

  return (
    <div className="min-h-screen flex flex-col bg-slate-50 text-slate-900">
      <TopHeader currentStep={step} onStepChange={goTo} errorCount={errorCount}
        isGenerating={Boolean(busy)} hasShots={shots.length > 0} hasDrafts={hasDrafts} />
      <main className="flex-1 w-full pb-20">
        {(busy || error || notice) && (
          <div className="max-w-3xl mx-auto px-4 pt-4 space-y-2">
            {busy && <p role="status" className="text-sm text-indigo-700 flex items-center gap-2">
              <Loader2 className="w-4 h-4 animate-spin" />{busy}…
            </p>}
            {error && (
              <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-800 break-words">
                <p>{error.message}</p>
                {splitErrors.filter((issue) => issue.shot_index == null || !shots.some((shot) => shot.shot_index === issue.shot_index))
                  .filter((issue) => issue.reason !== error.message)
                  .map((issue, index) => <p key={index}>{issue.shot_index != null && `第 ${issue.shot_index} 镜 · `}{issue.reason}</p>)}
                {error.outcomeUnknown && (
                  <p>{project ? '后端可能仍在处理。请先刷新项目确认结果，再决定是否重试。' : '后端可能已收到请求，请确认项目是否创建成功后再提交。'}</p>
                )}
                {project && <button type="button" disabled={Boolean(busy)} onClick={refreshCurrent}
                  className="mt-2 inline-flex items-center gap-1 font-medium underline disabled:opacity-50">
                  <RefreshCw className="w-3.5 h-3.5" />刷新项目状态
                </button>}
              </div>
            )}
            {notice && <p role="status" className="rounded-xl border border-indigo-100 bg-indigo-50 px-4 py-3 text-sm text-indigo-800">{notice}</p>}
          </div>
        )}
        {step === 1 && <StepInputNovel
          form={form} onChange={(key, value) => setForm((previous) => ({ ...previous, [key]: value }))}
          projectId={projectIdInput} onProjectIdChange={setProjectIdInput} onLoad={loadProject}
          onGenerateAndNext={splitNovel} isGenerating={Boolean(busy)}
          resume={Boolean(project?.shots.length && project.title === form.title.trim() && project.novel_text === form.novel_text.trim())}
        />}
        {step === 2 && <StepConfirmStoryboard project={project} selectedId={selectedShot?.id}
          onSelect={setSelectedId} issues={issues} drafts={drafts} onEdit={updateDraft}
          onSave={saveShot} onRepair={(shot) => saveShot(shot, true)}
          anchors={anchorDraft ?? anchorsOf(project)}
          onAnchorChange={(field, value) => {
            const next = { ...anchorsOf(project), ...anchorDraft, [field]: value };
            setAnchorDraft(Object.keys(next).some((key) => next[key] !== project[key]) ? next : null);
          }}
          onSaveAnchors={saveAnchors} hasAnchorDraft={anchorDraft !== null} hasDrafts={hasDrafts}
          disabled={Boolean(busy)} onPrevStep={() => goTo(1)} onGenerate={() => generate()}
        />}
        {step === 3 && <StepPreviewVideo project={project} selectedShot={selectedShot} onSelect={setSelectedId}
          issues={issues} logs={logs} metrics={metrics} metricsError={metricsError} lastRun={lastRun} progress={progress}
          disabled={Boolean(busy)} hasDrafts={hasDrafts} onRefresh={refreshCurrent}
          onGenerate={() => generate()} onRetry={generate} onPrevStep={() => goTo(2)}
        />}
      </main>
      {project && <TaskLogDrawer key={project.id} logs={logs} error={logsError} />}
    </div>
  );
}
