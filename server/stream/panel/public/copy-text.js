// «Копировать» и там, где панель открыта не через https и не с localhost: на
// http://192.168.…:8081 браузер navigator.clipboard не даёт вовсе.
async function copyText(text) {
  if (navigator.clipboard && window.isSecureContext) {
    try {
      await navigator.clipboard.writeText(text);
      return true;
    } catch (e) { /* запретили — пробуем по-старому */ }
  }
  const box = document.createElement('textarea');
  box.value = text;
  box.readOnly = true; // иначе на телефоне выедет клавиатура
  box.style.cssText = 'position:fixed;top:0;left:0;opacity:0';
  const focused = document.activeElement;
  document.body.append(box);
  box.select();
  let ok = false;
  try { ok = document.execCommand('copy'); } catch (e) { /* не вышло — скажем об этом */ }
  box.remove();
  if (focused && focused.focus) focused.focus();
  return ok;
}
