import React, { useState } from 'react';
import {
  ScrollText,
  X,
  Recycle,
  AlertCircle,
  CheckCircle2,
  Trash2,
} from 'lucide-react';

const STEP_BADGE_MAP = {
  LLM: 'bg-indigo-50 text-indigo-700 border-indigo-200',
  TTS: 'bg-sky-50 text-sky-700 border-sky-200',
  IMAGE: 'bg-violet-50 text-violet-700 border-violet-200',
  FFMPEG: 'bg-slate-100 text-slate-700 border-slate-200',
};

export default function TaskLogDrawer({ logs, onClearLogs }) {
  const [isOpen, setIsOpen] = useState(false);
  const [filter, setFilter] = useState('ALL');

  const reusedCount = logs.filter((l) => l.is_reused).length;
  const errorCount = logs.filter((l) => l.status !== 'SUCCESS').length;
  const totalMs = logs.reduce((acc, l) => acc + (l.duration_ms || 0), 0);

  const filteredLogs = logs.filter((log) => {
    if (filter === 'REUSED') return log.is_reused;
    if (filter === 'ERROR') return log.status !== 'SUCCESS';
    return true;
  });

  // 默认收起：右下角极简悬浮入口，不占满主画面
  if (!isOpen) {
    return (
      <div className="fixed bottom-5 right-5 z-40">
        <button
          type="button"
          onClick={() => setIsOpen(true)}
          className="inline-flex items-center gap-2 px-3.5 py-2 rounded-full bg-white/95 backdrop-blur border border-slate-200/90 shadow-md hover:shadow-lg hover:border-slate-300 text-xs font-medium text-slate-700 transition cursor-pointer"
        >
          <ScrollText className="w-3.5 h-3.5 text-indigo-600" />
          <span>查看生成日志</span>
          <span className="px-1.5 py-0.5 rounded-full bg-slate-100 text-[10px] font-semibold text-slate-600 tabular-nums">
            {logs.length}
          </span>
          {errorCount > 0 && (
            <span className="w-2 h-2 rounded-full bg-rose-500" />
          )}
        </button>
      </div>
    );
  }

  return (
    <div className="fixed bottom-4 right-4 z-50 w-[calc(100vw-2rem)] max-w-3xl bg-white rounded-2xl border border-slate-200 shadow-2xl overflow-hidden">
      {/* 抽屉顶部栏 */}
      <div className="px-4 py-3 border-b border-slate-100 flex items-center justify-between gap-3 flex-wrap bg-slate-50/70">
        <div className="flex items-center gap-2.5 flex-wrap">
          <div className="inline-flex items-center gap-1.5 text-xs font-semibold text-slate-800">
            <ScrollText className="w-4 h-4 text-indigo-600" />
            <span>生成日志</span>
            <code className="text-[10px] font-mono px-1.5 py-0.5 rounded bg-slate-200/70 text-slate-600">
              gen_task_log
            </code>
          </div>

          <span className="text-[11px] text-slate-500 tabular-nums">
            共 {logs.length} 条 · 复用 {reusedCount} 次 · 累计{' '}
            {(totalMs / 1000).toFixed(2)}s
          </span>
        </div>

        <div className="flex items-center gap-2">
          <div className="flex items-center gap-0.5 bg-slate-200/60 p-0.5 rounded-lg">
            {[
              { key: 'ALL', label: '全部' },
              { key: 'REUSED', label: '仅看复用' },
              { key: 'ERROR', label: '仅看异常' },
            ].map((tab) => (
              <button
                key={tab.key}
                type="button"
                onClick={() => setFilter(tab.key)}
                className={`px-2 py-0.5 rounded-md text-[11px] font-medium transition cursor-pointer ${
                  filter === tab.key
                    ? 'bg-white text-slate-900 shadow-2xs'
                    : 'text-slate-500 hover:text-slate-800'
                }`}
              >
                {tab.label}
              </button>
            ))}
          </div>

          {logs.length > 0 && (
            <button
              type="button"
              onClick={onClearLogs}
              title="清空日志"
              className="p-1.5 rounded-lg text-slate-400 hover:text-rose-600 hover:bg-rose-50 transition cursor-pointer"
            >
              <Trash2 className="w-3.5 h-3.5" />
            </button>
          )}

          <button
            type="button"
            onClick={() => setIsOpen(false)}
            aria-label="收起生成日志"
            className="p-1.5 rounded-lg text-slate-500 hover:text-slate-900 hover:bg-slate-200/60 transition cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>
      </div>

      {/* 简洁日志表格 */}
      <div className="max-h-72 overflow-y-auto px-4 py-2">
        {filteredLogs.length === 0 ? (
          <div className="py-8 text-center text-xs text-slate-400">
            当前筛选条件下暂无生成日志
          </div>
        ) : (
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-slate-100 text-[11px] font-semibold text-slate-400">
                <th className="py-2 pr-3 w-18">时间</th>
                <th className="py-2 pr-3 w-20">镜头</th>
                <th className="py-2 pr-3 w-20">步骤</th>
                <th className="py-2 pr-3 w-22 text-right">耗时</th>
                <th className="py-2 px-3 w-24">复用</th>
                <th className="py-2 pl-2">状态 / 信息</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 text-xs">
              {filteredLogs.map((log) => (
                <tr key={log.id} className="hover:bg-slate-50/80">
                  <td className="py-2 pr-3 font-mono text-[11px] text-slate-400 tabular-nums whitespace-nowrap">
                    {log.timestamp}
                  </td>
                  <td className="py-2 pr-3 font-medium text-slate-700 whitespace-nowrap">
                    {log.shot_label}
                  </td>
                  <td className="py-2 pr-3 whitespace-nowrap">
                    <span
                      className={`inline-block px-1.5 py-0.5 rounded text-[10px] font-mono font-semibold border ${
                        STEP_BADGE_MAP[log.step] || STEP_BADGE_MAP.FFMPEG
                      }`}
                    >
                      {log.step}
                    </span>
                  </td>
                  <td className="py-2 pr-3 text-right font-mono text-[11px] text-slate-600 tabular-nums whitespace-nowrap">
                    {log.duration_ms.toLocaleString()} ms
                  </td>
                  <td className="py-2 px-3 whitespace-nowrap">
                    {log.is_reused ? (
                      <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[10px] font-medium bg-emerald-50 text-emerald-700">
                        <Recycle className="w-2.5 h-2.5" />
                        已复用
                      </span>
                    ) : (
                      <span className="inline-flex items-center px-2 py-0.5 rounded-full text-[10px] font-medium bg-slate-100 text-slate-500">
                        新生成
                      </span>
                    )}
                  </td>
                  <td className="py-2 pl-2">
                    <div className="flex items-center gap-1.5 min-w-0">
                      {log.status === 'SUCCESS' ? (
                        <CheckCircle2 className="w-3.5 h-3.5 text-emerald-500 shrink-0" />
                      ) : (
                        <AlertCircle className="w-3.5 h-3.5 text-rose-500 shrink-0" />
                      )}
                      <span
                        className={`truncate ${
                          log.status === 'SUCCESS'
                            ? 'text-slate-600'
                            : 'text-rose-700 font-medium'
                        }`}
                      >
                        {log.message}
                      </span>
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
