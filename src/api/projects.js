const PROJECTS = '/api/projects';
const REQUEST_TIMEOUT = 15_000;
const STORYBOARD_TIMEOUT = 4 * 60_000;
const VIDEO_TIMEOUT = 20 * 60_000;

class ApiError extends Error {
  constructor(message, { status, data, outcomeUnknown = false } = {}) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.data = data;
    this.outcomeUnknown = outcomeUnknown;
  }
}

async function request(path, { method = 'GET', body, timeout = REQUEST_TIMEOUT } = {}) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeout);
  try {
    const response = await fetch(path, {
      method,
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: controller.signal,
    });
    const result = response.headers.get('content-type')?.includes('application/json')
      ? await response.json()
      : null;
    if (!response.ok || result?.code !== 0 || !('data' in result)) {
      throw new ApiError(result?.message || `接口返回异常（HTTP ${response.status}）`, {
        status: response.status,
        data: result?.data,
        outcomeUnknown: method !== 'GET' && (response.ok || response.status >= 500),
      });
    }
    return result.data;
  } catch (error) {
    if (error instanceof ApiError) throw error;
    const message = controller.signal.aborted
      ? '请求超时。'
      : '连接失败或响应中断，请检查后端和开发代理。';
    throw new ApiError(message, { outcomeUnknown: method !== 'GET' });
  } finally {
    clearTimeout(timer);
  }
}

const projectPath = (id) => `${PROJECTS}/${encodeURIComponent(id)}`;
const shotPath = (id, shotId) => `${projectPath(id)}/shots/${encodeURIComponent(shotId)}`;

export const projects = {
  create: (body) => request(PROJECTS, { method: 'POST', body }),
  get: (id) => request(projectPath(id)),
  split: (id) => request(`${projectPath(id)}/storyboard/generate`, {
    method: 'POST', timeout: STORYBOARD_TIMEOUT,
  }),
  updateShot: (id, shotId, body) => request(shotPath(id, shotId), { method: 'PUT', body }),
  repair: (id, shotId) => request(`${shotPath(id, shotId)}/repair`, {
    method: 'POST', timeout: STORYBOARD_TIMEOUT,
  }),
  updateAnchors: (id, body) => request(`${projectPath(id)}/anchors`, { method: 'PUT', body }),
  generate: (id) => request(`${projectPath(id)}/video/generate`, {
    method: 'POST', timeout: VIDEO_TIMEOUT,
  }),
  retry: (id, shotId) => request(`${shotPath(id, shotId)}/retry`, {
    method: 'POST', timeout: VIDEO_TIMEOUT,
  }),
  metrics: (id) => request(`${projectPath(id)}/metrics`),
  logs: (id) => request(`${projectPath(id)}/logs`),
};

export function validationShotIds(error) {
  if (error.status !== 422) return [];
  const ids = error.message.match(/镜头 ID \[([\d,\s]+)\]/)?.[1];
  return ids ? ids.match(/\d+/g) : [];
}
