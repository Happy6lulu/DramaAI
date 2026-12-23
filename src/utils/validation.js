import {
  INITIAL_PROJECT,
  INITIAL_SHOTS,
  MAX_NARRATION_LENGTH,
  SHOT_STATUS,
} from '../data/mockData';

/**
 * 校验单个分镜卡片的字段合法性（长小说解说模式）
 * 规则：
 * 1. narration_text 不能为空，且字数不能超过 300 字（超出 300 字标红提示“建议拆分成两镜”）
 * 2. image_prompt 不能为空白
 */
export function validateShot(shot) {
  const errors = [];
  const trimmedNarration = (shot.narration_text || '').trim();
  const trimmedPrompt = (shot.image_prompt || '').trim();

  if (!trimmedNarration) {
    errors.push({
      field: 'narration_text',
      code: 'NARRATION_EMPTY',
      message: '解说台词不能为空',
    });
  } else if (trimmedNarration.length > MAX_NARRATION_LENGTH) {
    errors.push({
      field: 'narration_text',
      code: 'NARRATION_TOO_LONG',
      message: `台词超长（当前 ${trimmedNarration.length} 字，上限 ${MAX_NARRATION_LENGTH} 字），建议拆分成两镜`,
    });
  }

  if (!trimmedPrompt) {
    errors.push({
      field: 'image_prompt',
      code: 'IMAGE_PROMPT_MISSING',
      message: '缺少画面描述',
    });
  }

  return {
    isValid: errors.length === 0,
    errors,
    hasNarrationError: errors.some((e) => e.field === 'narration_text'),
    hasPromptError: errors.some((e) => e.field === 'image_prompt'),
  };
}

/**
 * 根据长小说解说台词字数 Mock 估算真实配音时长（毫秒）
 * 长解说沉稳语速约 4 字/秒（250ms/字）+ 停顿缓冲，180~220 字对应约 46~56 秒
 */
export function estimateAudioDurationMs(narrationText) {
  const cleanLen = (narrationText || '').trim().length;
  if (cleanLen === 0) return 3000;
  const raw = 1200 + cleanLen * 245;
  return Math.max(3000, Math.round(raw / 500) * 500);
}

/**
 * 将单镜约 160~220 字的长解说台词，自动切分为适合 9:16 竖屏单行/双行展示的短字幕数组
 * 每条短字幕控制在 8~20 字左右，避免大段文字糊在屏幕上
 */
export function splitNarrationToSubtitles(narrationText) {
  const text = (narrationText || '').trim();
  if (!text) return [];

  // 先按中文/英文标点切分意群
  const rawClauses = text
    .split(/[。！？；，、：!?;\n]+/)
    .map((s) => s.trim())
    .filter(Boolean);

  const subtitles = [];
  for (const clause of rawClauses) {
    if (clause.length <= 18) {
      // 极短子句尝试与上一条合并（总长不超过 18 字）
      if (
        subtitles.length > 0 &&
        clause.length <= 5 &&
        subtitles[subtitles.length - 1].length + clause.length + 1 <= 18
      ) {
        subtitles[subtitles.length - 1] = `${subtitles[subtitles.length - 1]}，${clause}`;
      } else {
        subtitles.push(clause);
      }
    } else {
      // 超过 18 字的长分句均匀切分为短句
      const partsCount = Math.ceil(clause.length / 16);
      const step = Math.ceil(clause.length / partsCount);
      for (let i = 0; i < clause.length; i += step) {
        const piece = clause.slice(i, i + step).trim();
        if (piece) subtitles.push(piece);
      }
    }
  }

  return subtitles;
}

/**
 * 模拟从长篇小说章节提炼 6 幕核心剧情解说分镜
 */
export function generateLongNarrationShots(novelText) {
  const trimmed = (novelText || '').trim();
  // 默认示例或内容未大幅变化时，返回精编 6 幕长解说分镜
  if (!trimmed || trimmed === INITIAL_PROJECT.novel_text.trim()) {
    return INITIAL_SHOTS.map((shot) => ({
      ...shot,
      status: SHOT_STATUS.DONE,
      is_reused: false,
    }));
  }

  // 若用户粘贴了自己的长篇章节，按段落/篇幅提炼为 6 幕解说占位分镜
  const cleanText = trimmed.replace(/\s+/g, '');
  const segCount = 6;
  const themes = [
    'rain_tearing',
    'crowd_gaze',
    'jade_awakening',
    'spirit_forge',
    'secret_realm',
    'empress_vow',
  ];
  const motions = ['zoom_in', 'pan_left', 'zoom_in', 'zoom_out', 'pan_left', 'zoom_out'];
  const stageLabels = ['开篇冲突', '局势恶化', '关键转折', '蓄力破局', '风云再起', '高燃收尾'];

  const chunkSize = Math.max(1, Math.ceil(cleanText.length / segCount));
  return Array.from({ length: segCount }, (_, idx) => {
    const rawSlice = cleanText.slice(idx * chunkSize, (idx + 1) * chunkSize);
    const narration =
      rawSlice.length >= 60
        ? rawSlice.slice(0, 210)
        : `【${stageLabels[idx]}】${rawSlice || trimmed.slice(0, 80)}。随着剧情步步推进，矛盾在暗流涌动中迅速升级，主角在危机四伏的局面里保持冷静观察，为接下来彻底逆转局势埋下最关键的伏笔。`;
    const shotNum = idx + 1;
    const duration = estimateAudioDurationMs(narration);
    return {
      id: `shot-${shotNum}`,
      shot_index: shotNum,
      status:
        narration.length <= MAX_NARRATION_LENGTH
          ? SHOT_STATUS.DONE
          : SHOT_STATUS.VALIDATION_ERROR,
      narration_text: narration,
      image_prompt: `第 ${shotNum} 幕（${stageLabels[idx]}）：根据章节核心剧情提炼的 9:16 竖屏国风电影级动态漫画面，延续全局画风与主角外貌设定`,
      camera_motion: motions[idx % motions.length],
      audio_duration_ms: duration,
      is_reused: false,
      render_version: 1,
      scene_theme: themes[idx % themes.length],
      artifacts: {
        audio_file: `shot_${shotNum}_tts.mp3`,
        image_file: `shot_${shotNum}_frame.png`,
        video_file: `shot_${shotNum}.mp4`,
      },
    };
  });
}

/**
 * 格式化毫秒为秒（如 49000 -> "49.0s"）
 */
export function formatDurationSec(ms) {
  const safe = Number.isFinite(ms) && ms > 0 ? ms : 0;
  return `${(safe / 1000).toFixed(1)}s`;
}

/**
 * 格式化毫秒为 分:秒（如 303000 -> "05:03"）
 */
export function formatTimecode(ms) {
  const totalSec = Math.max(0, Math.round((ms || 0) / 1000));
  const mins = Math.floor(totalSec / 60);
  const secs = totalSec % 60;
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}

/**
 * 格式化毫秒为中文总时长（如 303000 -> "5分03秒"）
 */
export function formatDurationChinese(ms) {
  const totalSec = Math.max(0, Math.round((ms || 0) / 1000));
  const mins = Math.floor(totalSec / 60);
  const secs = totalSec % 60;
  if (mins === 0) return `${secs} 秒`;
  return `${mins} 分 ${String(secs).padStart(2, '0')} 秒`;
}

/**
 * 格式化当前时间为 HH:mm:ss
 */
export function formatNowTime() {
  const d = new Date();
  const pad = (n) => String(n).padStart(2, '0');
  return `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}
