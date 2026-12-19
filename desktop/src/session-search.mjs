function timestamp(value) {
  if (value == null || value === '') return NaN;
  return new Date(value).getTime();
}

export function searchSessions(sessions, projects, {query='', projectId='', filter='active'}={}) {
  const names = new Map(projects.map(project => [project.id, project.name]));
  const keyword = query.trim().toLowerCase();
  return [...sessions].reverse().filter(session => {
    if (projectId && session.projectId !== projectId) return false;
    if ((filter === 'active' && session.archived) || (filter === 'archived' && !session.archived)) return false;
    if (filter === 'pinned' && (session.archived || !session.pinned)) return false;
    return [session.title, names.get(session.projectId)].some(value => (value || '').toLowerCase().includes(keyword));
  }).sort((a,b) => (timestamp(b.updatedAt) || 0) - (timestamp(a.updatedAt) || 0));
}

export function sessionAge(value, now=Date.now()) {
  const time = timestamp(value);
  if (!Number.isFinite(time)) return '—';
  const minutes = Math.max(0, Math.floor((now-time)/60000));
  if (minutes < 1) return '刚刚';
  if (minutes < 60) return `${minutes}分钟前`;
  if (minutes < 1440) return `${Math.floor(minutes/60)}小时前`;
  return `${Math.floor(minutes/1440)}天前`;
}
