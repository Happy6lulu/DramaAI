import React, { useRef, useState } from 'react';
import { CheckCircle2, X, Film, Recycle, Clock } from 'lucide-react';
import TopHeader from './components/TopHeader';
import StepInputNovel from './components/StepInputNovel';
import StepConfirmStoryboard from './components/StepConfirmStoryboard';
import StepPreviewVideo from './components/StepPreviewVideo';
import TaskLogDrawer from './components/TaskLogDrawer';
import {
  INITIAL_PROJECT,
  INITIAL_SHOTS,
  INITIAL_TASK_LOGS,
  MAX_NARRATION_LENGTH,
  MOCK_REPAIR_PRESETS,
  MOCK_VALIDATION_ERROR_PATCH,
  SHOT_STATUS,
} from './data/mockData';
import {
  estimateAudioDurationMs,
  formatDurationChinese,
  formatDurationSec,
  formatNowTime,
  generateLongNarrationShots,
  splitNarrationToSubtitles,
  validateShot,
} from './utils/validation';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

let logSeq = 2000;
function createLogEntry({ shot_label, step, duration_ms, is_reused, status, message }) {
  logSeq += 1;
  return {
    id: `log-${logSeq}`,
    timestamp: formatNowTime(),
    shot_label,
    step,
    duration_ms,
    is_reused,
    status,
    message,
  };
}

export default function App() {
  const [currentStep, setCurrentStep] = useState(1);

  const [projectTitle, setProjectTitle] = useState(INITIAL_PROJECT.title);
  const [novelText, setNovelText] = useState(INITIAL_PROJECT.novel_text);
  const [styleAnchor, setStyleAnchor] = useState(INITIAL_PROJECT.style_anchor);
  const [characterAnchor, setCharacterAnchor] = useState(
    INITIAL_PROJECT.character_anchor
  );

  const [shots, setShots] = useState(INITIAL_SHOTS);
  const [selectedShotId, setSelectedShotId] = useState(INITIAL_SHOTS[0].id);
  const [taskLogs, setTaskLogs] = useState(INITIAL_TASK_LOGS);
  const [isGenerating, setIsGenerating] = useState(false);
  const [rerenderNotice, setRerenderNotice] = useState(null);
  const [exportModalInfo, setExportModalInfo] = useState(null);

  const shotCardRefs = useRef({});
  const narrationLogTimerRef = useRef(null);

  const appendLogs = (entries) => {
    const list = Array.isArray(entries) ? entries : [entries];
    setTaskLogs((prev) => [...list, ...prev].slice(0, 60));
  };

  const goToStep = (step) => {
    setCurrentStep(step);
    window.scrollTo({ top: 0, behavior: 'smooth' });
  };

  const totalDurationMs = shots.reduce(
    (sum, s) => sum + (s.audio_duration_ms || 0),
    0
  );
  const errorCount = shots.filter(
    (s) => !validateShot(s).isValid || s.status === SHOT_STATUS.VALIDATION_ERROR
  ).length;

  const handleSelectShot = (shotId, options = { scroll: false }) => {
    setSelectedShotId(shotId);
    if (options.scroll && shotCardRefs.current[shotId]) {
      shotCardRefs.current[shotId].scrollIntoView({
        behavior: 'smooth',
        block: 'center',
      });
    }
  };

  // 第 1 步：提炼长小说核心剧情并拆分 6 幕分镜，进入第 2 步
  const handleGenerateStoryboardAndNext = async () => {
    setIsGenerating(true);
    setRerenderNotice(null);
    await sleep(400);

    const nextShots = generateLongNarrationShots(novelText);
    const nextTotalMs = nextShots.reduce(
      (sum, s) => sum + (s.audio_duration_ms || 0),
      0
    );

    setShots(nextShots);
    setSelectedShotId(nextShots[0]?.id || null);

    appendLogs(
      createLogEntry({
        shot_label: '全局',
        step: 'LLM',
        duration_ms: 2080,
        is_reused: false,
        status: 'SUCCESS',
        message: `提炼长篇章节核心剧情，生成 ${nextShots.length} 幕解说分镜（预计总时长 ${formatDurationChinese(
          nextTotalMs
        )}）`,
      })
    );

    setIsGenerating(false);
    goToStep(2);
  };

  // 第 2 步：模拟全量/增量合成成片并进入第 3 步预览
  const handleGenerateAndPreview = async () => {
    if (errorCount > 0 || shots.length === 0) return;
    setIsGenerating(true);
    setRerenderNotice(null);

    const snapshot = [...shots];
    let reusedCounter = 0;

    for (const target of snapshot) {
      if (target.status === SHOT_STATUS.DONE) {
        reusedCounter += 1;
        setShots((prev) =>
          prev.map((s) => (s.id === target.id ? { ...s, is_reused: true } : s))
        );
        appendLogs(
          createLogEntry({
            shot_label: `Shot #${target.shot_index}`,
            step: 'FFMPEG',
            duration_ms: 34,
            is_reused: true,
            status: 'SUCCESS',
            message: `第 ${target.shot_index} 幕内容未变更，直接复用缓存`,
          })
        );
        await sleep(75);
        continue;
      }

      const nextDuration = estimateAudioDurationMs(target.narration_text);
      const subCount = splitNarrationToSubtitles(target.narration_text).length;
      setShots((prev) =>
        prev.map((s) =>
          s.id === target.id
            ? {
                ...s,
                status: SHOT_STATUS.AUDIO_DONE,
                audio_duration_ms: nextDuration,
                is_reused: false,
              }
            : s
        )
      );
      appendLogs(
        createLogEntry({
          shot_label: `Shot #${target.shot_index}`,
          step: 'TTS',
          duration_ms: 1320 + target.shot_index * 85,
          is_reused: false,
          status: 'SUCCESS',
          message: `长解说配音完成（${formatDurationSec(
            nextDuration
          )}），自动切分 ${subCount} 条短字幕`,
        })
      );
      await sleep(150);

      setShots((prev) =>
        prev.map((s) =>
          s.id === target.id ? { ...s, status: SHOT_STATUS.IMAGE_DONE } : s
        )
      );
      appendLogs(
        createLogEntry({
          shot_label: `Shot #${target.shot_index}`,
          step: 'IMAGE',
          duration_ms: 2650 + target.shot_index * 120,
          is_reused: false,
          status: 'SUCCESS',
          message: `结合画风与主角设定生成第 ${target.shot_index} 幕关键帧`,
        })
      );
      await sleep(170);

      setShots((prev) =>
        prev.map((s) =>
          s.id === target.id
            ? {
                ...s,
                status: SHOT_STATUS.DONE,
                render_version: s.render_version + 1,
                is_reused: false,
              }
            : s
        )
      );
      appendLogs(
        createLogEntry({
          shot_label: `Shot #${target.shot_index}`,
          step: 'FFMPEG',
          duration_ms: 1180 + target.shot_index * 45,
          is_reused: false,
          status: 'SUCCESS',
          message: `按 ${formatDurationSec(nextDuration)} + 短字幕轨合成单幕视频`,
        })
      );
      await sleep(100);
    }

    appendLogs(
      createLogEntry({
        shot_label: '全局',
        step: 'FFMPEG',
        duration_ms: 1090,
        is_reused: false,
        status: 'SUCCESS',
        message: `成片拼接完成（共 ${snapshot.length} 幕，其中复用 ${reusedCounter} 幕）`,
      })
    );

    setIsGenerating(false);
    goToStep(3);
  };

  // 模拟分镜校验报错（第 2 镜台词超 300 字，第 4 镜画面描述为空）
  const handleSimulateValidationError = () => {
    setShots((prev) =>
      prev.map((shot) => {
        const patch = MOCK_VALIDATION_ERROR_PATCH[shot.shot_index];
        if (!patch) {
          return { ...shot, is_reused: true };
        }
        const updated = {
          ...shot,
          ...patch,
          status: SHOT_STATUS.VALIDATION_ERROR,
          is_reused: false,
        };
        if (patch.narration_text !== undefined) {
          updated.audio_duration_ms = estimateAudioDurationMs(patch.narration_text);
        }
        return updated;
      })
    );

    const shot2 = shots.find((s) => s.shot_index === 2);
    if (shot2) setSelectedShotId(shot2.id);

    setRerenderNotice(null);
    appendLogs([
      createLogEntry({
        shot_label: 'Shot #2',
        step: 'LLM',
        duration_ms: 21,
        is_reused: false,
        status: 'VALIDATION_ERROR',
        message: `校验失败：台词超过 ${MAX_NARRATION_LENGTH} 字上限（当前 ${MOCK_VALIDATION_ERROR_PATCH[2].narration_text.length} 字），建议拆分成两镜`,
      }),
      createLogEntry({
        shot_label: 'Shot #4',
        step: 'LLM',
        duration_ms: 15,
        is_reused: false,
        status: 'VALIDATION_ERROR',
        message: '校验失败：画面描述为空',
      }),
    ]);
  };

  // 错题本：定向修复异常镜头（不影响其余正常镜头）
  const handleRepairAllErrors = async () => {
    const invalidShots = shots.filter((s) => !validateShot(s).isValid);
    if (invalidShots.length === 0) return;

    setIsGenerating(true);
    await sleep(340);

    const invalidIds = new Set(invalidShots.map((s) => s.id));
    const validIndexes = shots
      .filter((s) => !invalidIds.has(s.id))
      .map((s) => s.shot_index);

    setShots((prev) =>
      prev.map((shot) => {
        if (!invalidIds.has(shot.id)) {
          return { ...shot, is_reused: true };
        }
        const preset = MOCK_REPAIR_PRESETS[shot.shot_index];
        const validation = validateShot(shot);
        const nextNarration = validation.hasNarrationError
          ? preset?.narration_text ||
            shot.narration_text.slice(0, MAX_NARRATION_LENGTH - 10)
          : shot.narration_text;
        const nextPrompt = validation.hasPromptError
          ? preset?.image_prompt ||
            `结合全局画风与主角设定补全第 ${shot.shot_index} 幕电影级画面构图`
          : shot.image_prompt;

        return {
          ...shot,
          narration_text: nextNarration,
          image_prompt: nextPrompt,
          audio_duration_ms: estimateAudioDurationMs(nextNarration),
          status: SHOT_STATUS.DONE,
          is_reused: false,
          render_version: shot.render_version + 1,
        };
      })
    );

    const newLogs = [];
    invalidShots.forEach((s) => {
      newLogs.push(
        createLogEntry({
          shot_label: `Shot #${s.shot_index}`,
          step: 'LLM',
          duration_ms: 820 + s.shot_index * 45,
          is_reused: false,
          status: 'SUCCESS',
          message: '定向修复完成，异常字段已恢复合规',
        })
      );
      newLogs.push(
        createLogEntry({
          shot_label: `Shot #${s.shot_index}`,
          step: 'FFMPEG',
          duration_ms: 1120,
          is_reused: false,
          status: 'SUCCESS',
          message: `仅重渲染第 ${s.shot_index} 镜`,
        })
      );
    });

    validIndexes.forEach((idx) => {
      newLogs.push(
        createLogEntry({
          shot_label: `Shot #${idx}`,
          step: 'FFMPEG',
          duration_ms: 18,
          is_reused: true,
          status: 'SUCCESS',
          message: '未受修复影响，直接复用原有缓存',
        })
      );
    });

    appendLogs(newLogs);
    setRerenderNotice({
      text: `仅重渲染第 ${invalidShots
        .map((s) => s.shot_index)
        .join('、')} 镜，其余镜头已复用`,
      detail:
        validIndexes.length > 0
          ? `第 ${validIndexes.join('、')} 镜保持原样，未触发重复生成`
          : undefined,
    });
    setIsGenerating(false);
  };

  // 单镜修复
  const handleRepairShot = async (shotId) => {
    const target = shots.find((s) => s.id === shotId);
    if (!target) return;

    setIsGenerating(true);
    await sleep(280);

    const preset = MOCK_REPAIR_PRESETS[target.shot_index];
    const validation = validateShot(target);
    const nextNarration = validation.hasNarrationError
      ? preset?.narration_text ||
        target.narration_text.slice(0, MAX_NARRATION_LENGTH - 10)
      : target.narration_text;
    const nextPrompt = validation.hasPromptError
      ? preset?.image_prompt ||
        `结合整体画风补全第 ${target.shot_index} 幕动态漫画面描述`
      : target.image_prompt;
    const nextDuration = estimateAudioDurationMs(nextNarration);

    setShots((prev) =>
      prev.map((s) => {
        if (s.id !== shotId) return { ...s, is_reused: true };
        return {
          ...s,
          narration_text: nextNarration,
          image_prompt: nextPrompt,
          audio_duration_ms: nextDuration,
          status: SHOT_STATUS.DONE,
          is_reused: false,
          render_version: s.render_version + 1,
        };
      })
    );

    appendLogs([
      createLogEntry({
        shot_label: `Shot #${target.shot_index}`,
        step: 'LLM',
        duration_ms: 780,
        is_reused: false,
        status: 'SUCCESS',
        message: `单镜修复完成，预计时长 ${formatDurationSec(nextDuration)}`,
      }),
      createLogEntry({
        shot_label: `Shot #${target.shot_index}`,
        step: 'FFMPEG',
        duration_ms: 1080,
        is_reused: false,
        status: 'SUCCESS',
        message: '仅重渲染该镜头，其余镜头已复用',
      }),
    ]);

    setRerenderNotice({
      text: '仅重渲染该镜头，其余镜头已复用',
      detail: `第 ${target.shot_index} 镜已完成修复并同步至时间轴`,
    });
    setIsGenerating(false);
  };

  // 单镜重做
  const handleRerunShot = async (shotId) => {
    const target = shots.find((s) => s.id === shotId);
    if (!target || !validateShot(target).isValid) return;

    setIsGenerating(true);
    const nextDuration = estimateAudioDurationMs(target.narration_text);
    const subCount = splitNarrationToSubtitles(target.narration_text).length;

    setShots((prev) =>
      prev.map((s) =>
        s.id === shotId
          ? {
              ...s,
              status: SHOT_STATUS.AUDIO_DONE,
              audio_duration_ms: nextDuration,
              is_reused: false,
            }
          : { ...s, is_reused: true }
      )
    );
    await sleep(180);

    setShots((prev) =>
      prev.map((s) =>
        s.id === shotId ? { ...s, status: SHOT_STATUS.IMAGE_DONE } : s
      )
    );
    await sleep(220);

    setShots((prev) =>
      prev.map((s) =>
        s.id === shotId
          ? {
              ...s,
              status: SHOT_STATUS.DONE,
              render_version: s.render_version + 1,
              is_reused: false,
            }
          : s
      )
    );

    appendLogs([
      createLogEntry({
        shot_label: `Shot #${target.shot_index}`,
        step: 'TTS',
        duration_ms: 1380,
        is_reused: false,
        status: 'SUCCESS',
        message: `重做长解说配音（${formatDurationSec(
          nextDuration
        )}），切分 ${subCount} 条短字幕`,
      }),
      createLogEntry({
        shot_label: `Shot #${target.shot_index}`,
        step: 'IMAGE',
        duration_ms: 2740,
        is_reused: false,
        status: 'SUCCESS',
        message: '单幕重绘关键帧完成',
      }),
      createLogEntry({
        shot_label: `Shot #${target.shot_index}`,
        step: 'FFMPEG',
        duration_ms: 1140,
        is_reused: false,
        status: 'SUCCESS',
        message: '仅重渲染该镜头，其余镜头已复用',
      }),
    ]);

    setRerenderNotice({
      text: '仅重渲染该镜头，其余镜头已复用',
      detail: `第 ${target.shot_index} 镜已重新生成并对齐时间轴`,
    });
    setIsGenerating(false);
  };

  // 字段实时编辑（修改台词自动重算时长、重新切分短字幕、顺延时间轴）
  const handleUpdateField = (shotId, field, value) => {
    const targetShot = shots.find((s) => s.id === shotId);
    if (!targetShot) return;

    const nextCandidate = { ...targetShot, [field]: value };
    const nextValidation = validateShot(nextCandidate);
    const nextDuration =
      field === 'narration_text'
        ? estimateAudioDurationMs(value)
        : targetShot.audio_duration_ms;

    setShots((prev) =>
      prev.map((shot) => {
        if (shot.id !== shotId) {
          return field === 'narration_text' || field === 'camera_motion'
            ? { ...shot, is_reused: true }
            : shot;
        }
        return {
          ...shot,
          [field]: value,
          audio_duration_ms: nextDuration,
          status: nextValidation.isValid
            ? SHOT_STATUS.DONE
            : SHOT_STATUS.VALIDATION_ERROR,
          is_reused: false,
          render_version:
            (field === 'narration_text' || field === 'camera_motion') &&
            nextValidation.isValid
              ? shot.render_version + 1
              : shot.render_version,
        };
      })
    );

    if (field === 'narration_text' && nextValidation.isValid) {
      const subCount = splitNarrationToSubtitles(value).length;
      setRerenderNotice({
        text: '仅重渲染该镜头，其余镜头已复用',
        detail: `第 ${targetShot.shot_index} 镜已更新为 ${formatDurationSec(
          nextDuration
        )}（自动切分 ${subCount} 条短字幕），后续时间轴已自动顺延`,
      });

      if (narrationLogTimerRef.current) {
        clearTimeout(narrationLogTimerRef.current);
      }
      narrationLogTimerRef.current = setTimeout(() => {
        appendLogs([
          createLogEntry({
            shot_label: `Shot #${targetShot.shot_index}`,
            step: 'TTS',
            duration_ms: 1240,
            is_reused: false,
            status: 'SUCCESS',
            message: `台词变更触发局部重配音，新时长 ${formatDurationSec(
              nextDuration
            )}，切分 ${subCount} 条短字幕`,
          }),
          createLogEntry({
            shot_label: `Shot #${targetShot.shot_index}`,
            step: 'FFMPEG',
            duration_ms: 1020,
            is_reused: false,
            status: 'SUCCESS',
            message: '仅重渲染该镜头，其余镜头已复用',
          }),
        ]);
      }, 650);
    }
  };

  // 删除 / 新增 / 重置
  const handleDeleteShot = (shotId) => {
    setShots((prev) => {
      const remaining = prev
        .filter((s) => s.id !== shotId)
        .map((s, idx) => ({
          ...s,
          shot_index: idx + 1,
          artifacts: {
            audio_file: `shot_${idx + 1}_tts.mp3`,
            image_file: `shot_${idx + 1}_frame.png`,
            video_file: `shot_${idx + 1}.mp4`,
          },
        }));
      if (selectedShotId === shotId) {
        setSelectedShotId(remaining[0]?.id || null);
      }
      return remaining;
    });
  };

  const handleAddShot = () => {
    const nextIdx = shots.length + 1;
    const themes = [
      'rain_tearing',
      'crowd_gaze',
      'jade_awakening',
      'spirit_forge',
      'secret_realm',
      'empress_vow',
    ];
    const defaultText =
      '大比落幕之后，青云宗内暗流涌动。林晚没有在赞誉声中停留，而是悄然离开演武场，向着更深处的古遗迹启程。袖中的青色古玉再次发出微弱共鸣，似乎在指引着三百年前女帝陨落之地的真正秘密。一场席卷整个修真界的风暴，才刚刚拉开序幕。';
    const newShot = {
      id: `shot-${Date.now()}`,
      shot_index: nextIdx,
      status: SHOT_STATUS.PENDING,
      narration_text: defaultText,
      image_prompt:
        '暮色下的山巅古道，林晚负剑远望云海深处的古老遗迹，袖口青玉微亮，9:16 竖屏电影级远景构图',
      camera_motion: 'zoom_in',
      audio_duration_ms: estimateAudioDurationMs(defaultText),
      is_reused: false,
      render_version: 1,
      scene_theme: themes[(nextIdx - 1) % themes.length],
      artifacts: {
        audio_file: `shot_${nextIdx}_tts.mp3`,
        image_file: `shot_${nextIdx}_frame.png`,
        video_file: `shot_${nextIdx}.mp4`,
      },
    };
    setShots((prev) => [...prev, newShot]);
    setSelectedShotId(newShot.id);
  };

  const handleResetDemo = () => {
    setShots(INITIAL_SHOTS);
    setSelectedShotId(INITIAL_SHOTS[0].id);
    setRerenderNotice(null);
    setTaskLogs(INITIAL_TASK_LOGS);
  };

  // 第 3 步：导出成片
  const handleExport = () => {
    if (errorCount > 0 || shots.length === 0) return;

    const reusedShots = shots.filter((s) => s.is_reused).length;
    appendLogs(
      createLogEntry({
        shot_label: '全局',
        step: 'FFMPEG',
        duration_ms: 1460,
        is_reused: false,
        status: 'SUCCESS',
        message: `导出成片完成：${projectTitle}（${shots.length} 幕，总时长 ${formatDurationChinese(
          totalDurationMs
        )}）`,
      })
    );

    setExportModalInfo({
      filename: `${projectTitle.replace(/[《》：:\s]/g, '_')}_9x16.mp4`,
      shotCount: shots.length,
      reusedShots,
      totalDurationMs,
    });
  };

  return (
    <div className="min-h-screen flex flex-col bg-slate-50 text-slate-900">
      {/* 极简顶部导航栏 + 居中 3 步向导进度条 */}
      <TopHeader
        currentStep={currentStep}
        onStepChange={goToStep}
        errorCount={errorCount}
        isGenerating={isGenerating}
      />

      {/* 当前步骤主视图 */}
      <main className="flex-1 w-full pb-20">
        {currentStep === 1 && (
          <StepInputNovel
            projectTitle={projectTitle}
            novelText={novelText}
            styleAnchor={styleAnchor}
            characterAnchor={characterAnchor}
            onTitleChange={setProjectTitle}
            onNovelTextChange={setNovelText}
            onStyleAnchorChange={setStyleAnchor}
            onCharacterAnchorChange={setCharacterAnchor}
            onGenerateAndNext={handleGenerateStoryboardAndNext}
            isGenerating={isGenerating}
          />
        )}

        {currentStep === 2 && (
          <StepConfirmStoryboard
            shots={shots}
            selectedShotId={selectedShotId}
            isGenerating={isGenerating}
            onSelectShot={(id) => handleSelectShot(id, { scroll: false })}
            onUpdateField={handleUpdateField}
            onRepairShot={handleRepairShot}
            onRepairAllErrors={handleRepairAllErrors}
            onRerunShot={handleRerunShot}
            onDeleteShot={handleDeleteShot}
            onAddShot={handleAddShot}
            onResetDemo={handleResetDemo}
            onSimulateValidationError={handleSimulateValidationError}
            onPrevStep={() => goToStep(1)}
            onGenerateAndPreview={handleGenerateAndPreview}
            shotCardRefs={shotCardRefs}
          />
        )}

        {currentStep === 3 && (
          <StepPreviewVideo
            projectTitle={projectTitle}
            shots={shots}
            selectedShotId={selectedShotId}
            onSelectShot={(id) => handleSelectShot(id, { scroll: false })}
            onUpdateField={handleUpdateField}
            onPrevStep={() => goToStep(2)}
            onExport={handleExport}
            rerenderNotice={rerenderNotice}
            errorCount={errorCount}
          />
        )}
      </main>

      {/* 右下角极简折叠入口「查看生成日志」 */}
      <TaskLogDrawer logs={taskLogs} onClearLogs={() => setTaskLogs([])} />

      {/* 导出成片成功弹窗 */}
      {exportModalInfo && (
        <div
          className="fixed inset-0 z-50 bg-slate-900/35 backdrop-blur-[2px] flex items-center justify-center p-4"
          onClick={() => setExportModalInfo(null)}
        >
          <div
            className="bg-white rounded-2xl border border-slate-200 shadow-xl max-w-md w-full p-6 space-y-4"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-start justify-between gap-3">
              <div className="flex items-center gap-3">
                <div className="w-10 h-10 rounded-xl bg-emerald-50 text-emerald-600 flex items-center justify-center">
                  <CheckCircle2 className="w-5 h-5" />
                </div>
                <div>
                  <h3 className="text-base font-semibold text-slate-900">
                    成片已准备就绪
                  </h3>
                  <p className="text-xs text-slate-500 mt-0.5">
                    Mock 导出完成，详情已同步记录到生成日志
                  </p>
                </div>
              </div>
              <button
                type="button"
                onClick={() => setExportModalInfo(null)}
                className="p-1 rounded-lg text-slate-400 hover:text-slate-600 hover:bg-slate-100 cursor-pointer"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            <div className="rounded-xl bg-slate-50 border border-slate-200/80 p-4 space-y-2.5 text-xs">
              <div className="flex items-center justify-between gap-2">
                <span className="text-slate-500 inline-flex items-center gap-1.5">
                  <Film className="w-3.5 h-3.5" />
                  输出文件
                </span>
                <span className="font-mono font-medium text-slate-800 truncate max-w-[230px]">
                  {exportModalInfo.filename}
                </span>
              </div>
              <div className="flex items-center justify-between gap-2">
                <span className="text-slate-500 inline-flex items-center gap-1.5">
                  <Clock className="w-3.5 h-3.5" />
                  成片时长
                </span>
                <span className="font-semibold text-slate-800 tabular-nums">
                  {formatDurationChinese(exportModalInfo.totalDurationMs)}（共{' '}
                  {exportModalInfo.shotCount} 幕）
                </span>
              </div>
              <div className="flex items-center justify-between gap-2">
                <span className="text-slate-500 inline-flex items-center gap-1.5">
                  <Recycle className="w-3.5 h-3.5 text-emerald-600" />
                  复用命中
                </span>
                <span className="font-medium text-emerald-700">
                  复用 {exportModalInfo.reusedShots} / {exportModalInfo.shotCount} 幕
                </span>
              </div>
            </div>

            <div className="flex justify-end pt-1">
              <button
                type="button"
                onClick={() => setExportModalInfo(null)}
                className="px-4 py-2 rounded-xl text-xs font-semibold text-white bg-indigo-600 hover:bg-indigo-700 transition cursor-pointer"
              >
                完成
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
