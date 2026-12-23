// Обновление из панели: какая версия новее и что показывать, пока оно ставится.

// Числовое сравнение по компонентам (1.10.0 > 1.9.0) - строковое сравнение
// версий врёт на двузначных номерах. Нечисловые версии (напр. "dev") — не
// считаем меньше/больше ничего, isVersionNewer просто вернёт false.
function isVersionNewer(a, b) {
  const pa = String(a).split('.').map(Number);
  const pb = String(b).split('.').map(Number);
  if (pa.some(Number.isNaN) || pb.some(Number.isNaN)) return false;
  for (let i = 0; i < Math.max(pa.length, pb.length); i++) {
    const diff = (pa[i] || 0) - (pb[i] || 0);
    if (diff !== 0) return diff > 0;
  }
  return false;
}

// «Перезапускаю» update.ps1 шлёт последним, с номером новой версии: PowerShell ждёт и установщик,
// и запущенный им start.bat. То есть попадает оно уже в новую панель, ждать той нечего — иначе
// страница через пять минут врёт «не перезапустилось само», а keeper.js перестаёт поднимать сервер.
function readUpdateProgress(body, bootVersion) {
  const { status, percent, message } = body || {};
  if (status === 'restarting' && message && message === bootVersion) {
    return { status: 'idle', percent: 0, message: '' };
  }
  return {
    status: String(status || 'idle'),
    percent: Math.min(100, Math.max(0, Number(percent) || 0)),
    message: String(message || ''),
  };
}

module.exports = { isVersionNewer, readUpdateProgress };
