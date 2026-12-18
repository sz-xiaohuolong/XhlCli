import { parseUnifiedDiff } from './annotations.mjs';

export const running = turn => ['running','approval','plan_review','canceling'].includes(turn?.status);
export const hasChanges = turn => !!(turn?.before && turn.after && turn.changeCount !== 0);

export function pendingApproval(turn) {
  if (turn?.status !== 'approval') return null;
  const events = turn.events || [];
  const resolved = new Set(events.filter(e => ['approval.resolved','approval.automatic'].includes(e.type)).map(e => e.data.id));
  const data = events.findLast(e => e.type === 'approval.request')?.data;
  return data?.id && data.request && data.request.toolName !== 'plan.execute' && !resolved.has(data.id) ? data : null;
}

// 只合并相邻的成功调用，失败、尚无结果的调用和所有正文都保留原位。
export function groupTools(items) {
  const result = [];
  for (const item of items) {
    if (item.type !== 'tool' || item.result?.status !== 'SUCCESS') {
      result.push(item);
      continue;
    }
    if (result.at(-1)?.type !== 'group') result.push({type:'group',items:[]});
    result.at(-1).items.push(item);
  }
  return result;
}

export function toolSummary(items) {
  const counts = new Map();
  for (const {call} of items) {
    const label = ({read_file:'读取',write_file:'写入',apply_patch:'应用补丁',execute_command:'执行命令'})[call.name] || call.name;
    counts.set(label, (counts.get(label) || 0) + 1);
  }
  // 多次操作可能落在同一个文件上，不能把调用数当成已修改文件数。
  return [...counts].map(([name,count]) => `${name} ${count} 次`).join('，');
}

export function diffStats(files) {
  if (!files?.length) return null;
  const counts = {added:0, removed:0};
  for (const file of files) {
    if (!file.diff || file.diff.includes('差异过长，已截断显示。')) return null;
    const lines = file.lines || parseUnifiedDiff(file.diff);
    if (!lines.some(l => l.type === 'hunk')) return null;
    for (const line of lines) {
      if (line.type === 'add') counts.added++;
      if (line.type === 'del') counts.removed++;
    }
  }
  return counts;
}

// 来源只允许是该轮次实际返回的差异。根目录与子目录同名时，裸文件名也不能猜。
export function fileIndex(files) {
  const index = new Map();
  for (const {path} of files || []) {
    const name = path.split('/').at(-1);
    index.set(name, index.has(name) ? null : path);
    if (name !== path) index.set(path,path);
    index.set('./'+path,path);
  }
  return index;
}
