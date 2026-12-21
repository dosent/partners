export const STAFFING_CANDIDATE_TEXT_KEYS = [
  'title', 'close', 'attached', 'empty', 'search', 'find', 'results', 'noResults',
  'choose', 'attach', 'download', 'remove', 'previous', 'next', 'refresh',
  'loading', 'error', 'forbidden', 'conflict', 'missingCv', 'added', 'removed',
];

export function staffingCandidateText(content) {
  const values = STAFFING_CANDIDATE_TEXT_KEYS.map(key => [
    key, content?.strings?.[`staffCandidates.${key}`],
  ]);
  if (values.some(([, value]) => typeof value !== 'string' || !value.trim())) return null;
  return Object.fromEntries(values);
}
