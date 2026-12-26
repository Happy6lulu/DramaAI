export const MAX_NARRATION_LENGTH = 300;

export const SHOT_STATUS = {
  PENDING: 'PENDING',
  VALIDATION_ERROR: 'VALIDATION_ERROR',
  AUDIO_DONE: 'AUDIO_DONE',
  IMAGE_DONE: 'IMAGE_DONE',
  DONE: 'DONE',
  FAILED: 'FAILED',
};

export const STATUS_META = {
  PENDING: {
    label: 'PENDING',
    zh: '待生成',
    badgeClass: 'bg-slate-100 text-slate-600 border-slate-200',
    dotClass: 'bg-slate-400',
  },
  VALIDATION_ERROR: {
    label: 'VALIDATION_ERROR',
    zh: '待修复',
    badgeClass: 'bg-rose-50 text-rose-700 border-rose-200',
    dotClass: 'bg-rose-500',
  },
  AUDIO_DONE: {
    label: 'AUDIO_DONE',
    zh: '配音完成',
    badgeClass: 'bg-sky-50 text-sky-700 border-sky-200',
    dotClass: 'bg-sky-500',
  },
  IMAGE_DONE: {
    label: 'IMAGE_DONE',
    zh: '画面完成',
    badgeClass: 'bg-violet-50 text-violet-700 border-violet-200',
    dotClass: 'bg-violet-500',
  },
  DONE: {
    label: 'DONE',
    zh: '已完成',
    badgeClass: 'bg-emerald-50 text-emerald-700 border-emerald-200',
    dotClass: 'bg-emerald-500',
  },
  FAILED: {
    label: 'FAILED',
    zh: '执行失败',
    badgeClass: 'bg-amber-50 text-amber-800 border-amber-300',
    dotClass: 'bg-amber-500',
  },
};

export const CAMERA_MOTION_OPTIONS = [
  { value: 'zoom_in', label: 'zoom_in（缓慢推进）', shortLabel: '缓慢推进' },
  { value: 'zoom_out', label: 'zoom_out（镜头拉远）', shortLabel: '镜头拉远' },
  { value: 'pan_left', label: 'pan_left（向左摇镜）', shortLabel: '向左摇镜' },
];

const EDITABLE_FIELDS = ['narration_text', 'image_prompt', 'camera_motion'];

export function shotFields(shot) {
  return Object.fromEntries(EDITABLE_FIELDS.map((key) => [key, shot[key]]));
}

export function anchorsOf(source) {
  return { style_anchor: source.style_anchor ?? '', character_anchor: source.character_anchor ?? '' };
}

export function shotValidation(shot, saved, rejected) {
  if (shot.status !== SHOT_STATUS.VALIDATION_ERROR && !rejected) return [];
  if (saved?.errors.length && EDITABLE_FIELDS.every((key) => saved.shot[key] === shot[key])) {
    return saved.errors;
  }

  // Project detail and generation's HTTP 422 only identify invalid shots.
  const errors = [];
  const narration = (shot.narration_text ?? '').trim();
  if (!narration) errors.push({ field: 'narration_text', reason: '解说台词不能为空' });
  else if (narration.length > MAX_NARRATION_LENGTH) {
    errors.push({ field: 'narration_text', reason: `解说台词为 ${narration.length} 字符，超过默认上限 ${MAX_NARRATION_LENGTH}` });
  }
  if (!shot.image_prompt?.trim()) errors.push({ field: 'image_prompt', reason: '缺少画面描述' });
  if (!CAMERA_MOTION_OPTIONS.some((option) => option.value === shot.camera_motion)) {
    errors.push({ field: 'camera_motion', reason: '运镜须为 zoom_in、zoom_out 或 pan_left' });
  }
  return errors.length ? errors : [{ reason: '该镜头未通过后端校验，请检查台词、画面描述和运镜。' }];
}

export function formatDuration(ms) {
  return ms == null ? '待生成' : `${(ms / 1000).toFixed(1)} 秒`;
}

export function isMock(url) {
  return url?.startsWith('mock://');
}

export function statusMeta(status) {
  return STATUS_META[status === 'VIDEO_DONE' ? 'DONE' : status] ?? STATUS_META.PENDING;
}
