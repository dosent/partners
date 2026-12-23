export const STAFFING_CANDIDATE_TEXT_KEYS = [
  'title', 'close', 'attached', 'empty', 'search', 'find', 'results', 'noResults',
  'choose', 'attach', 'download', 'remove', 'previous', 'next', 'refresh',
  'loading', 'error', 'forbidden', 'conflict', 'missingCv', 'added', 'removed',
];

export const STAFFING_CANDIDATE_EXTRA_COPY = {
  searchHint: 'ФИО, роль или технология',
  unnamed: 'Имя не указано',
  alreadyAttached: 'Уже прикреплён',
  resultPages: 'Страницы результатов поиска',
  previousResults: 'Предыдущие результаты',
  nextResults: 'Следующие результаты',
  copyLink: 'Скопировать ссылку',
  copied: 'Ссылка на CV скопирована.',
  partnerCopy: 'CV для партнёра',
  useAttachedCv: 'Использовать прикреплённое CV',
  replacePartnerCopy: 'Заменить CV для партнёра',
  invalidPartnerCopy: 'Выберите PDF или DOCX размером до 20 МБ.',
  copyPrepared: 'Копия CV для партнёра готова.',
  completeAndTransfer: 'Завершить подбор и передать CV',
  transfer: 'Передать CV партнёру',
  transferred: 'Резюме переданы партнёру.',
  transferHelp: 'Выберите CV для партнёра у каждого кандидата.',
  completed: 'Подбор завершён',
};

export function staffingCandidateText(content) {
  const values = STAFFING_CANDIDATE_TEXT_KEYS.map(key => [
    key, content?.strings?.[`staffCandidates.${key}`],
  ]);
  if (values.some(([, value]) => typeof value !== 'string' || !value.trim())) return null;
  return { ...Object.fromEntries(values), ...Object.fromEntries(
    Object.entries(STAFFING_CANDIDATE_EXTRA_COPY).map(([key, fallback]) => [
      key, content?.strings?.[`staffCandidates.${key}`]?.trim() || fallback,
    ]),
  ) };
}
