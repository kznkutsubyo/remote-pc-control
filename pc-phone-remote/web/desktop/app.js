const ADMIN_TOKEN = window.__PCPR_ADMIN_TOKEN__ || "";

const I18N = {
  ru: {
    tabQr: "QR-подключение",
    tabSettings: "Настройки и Сеть",
    tabUnlock: "Вход с экрана",
    tabPro: "Studio Pro и WoL",
    tabFiles: "Файлы и Сервер",
    checkUpdShort: "Обновления",
    tlsTitle: "Локальный HTTPS (PWA + Шифрование)",
    pairedDevicesTitle: "Привязанные устройства",
    pairedDevicesSub: "Каждому телефону выдаётся индивидуальный токен вместо постоянного PIN",
    revokeAllBtn: "Отозвать все",
    pairedDevicesEmpty: "Пока нет привязанных устройств — отсканируйте QR-код телефоном.",
    revokeOneBtn: "Отозвать",
    builderTitle: "Конструктор кнопок Studio Pro",
    builderDesc: "Создайте свои кнопки запуска сайтов, программ и горячих клавиш — они сразу появятся на iPhone, Android и в Web PWA.",
    addCustomBtn: "Добавить кнопку",
    wolDiagTitle: "Диагностика Wake-on-LAN и Обновления",
    wolDiagDesc: "Проверьте готовность сетевой карты и Windows к пробуждению компьютера по сети.",
    runWolDiagBtn: "Проверить WoL",
    autofixWolBtn: "Авто-исправление (UAC)",
    updTitle: "Обновления PC Phone Remote",
    checkUpdBtn: "Проверить GitHub",
    doctorTitle: "Системная диагностика (System Doctor / Wayland)",
    doctorDesc: "Проверяет готовность xdg-desktop-portal (ScreenCast + RemoteDesktop), аудио, захвата экрана, ввода, loginctl и polkit.",
    runDoctorBtn: "Запустить диагностику",
    doctorIdleHint: "Нажмите «Запустить диагностику» или запустите сервер с флагом --doctor.",
    qrTitle: "Подключение телефона по QR-коду",
    qrDesc: "Откройте приложение на телефоне и нажмите «Сканировать QR» — компьютер и PIN добавятся мгновенно без ручного ввода IP.",
    selectIpHint: "Локальный IP-адрес компьютера (выберите вашу Wi-Fi / LAN сеть):",
    copyLink: "Копировать ссылку",
    openPair: "Страница /pair",
    radarTitle: "Радар подключения и Телеметрия",
    radarDesc: "Отслеживает сканирование QR и запросы от вашего смартфона в реальном времени.",
    secTitle: "PIN-код, папка обмена и RDP",
    secDesc: "Единый PIN используется для доступа телефона к ПК и для быстрого входа с экрана блокировки.",
    pinLabel: "Единый PIN-код",
    showPin: "Показывать PIN",
    generatePin: "Сгенерировать PIN",
    openShare: "Открыть папку обмена",
    portLabel: "Порт HTTP-сервера",
    shareDirLabel: "Папка обмена файлами (Share Dir)",
    saveApply: "Сохранить и применить",
    sysTitle: "Автозапуск и Сеть",
    sysDesc: "Настройте фоновый запуск при включении ПК и правила брандмауэра в один клик.",
    autostartTitle: "Автозапуск при старте системы",
    fwTitle: "Правило Брандмауэра (TCP/UDP)",
    openFwBtn: "Открыть порты",
    macTitle: "Wake-on-LAN MAC адрес",
    unlockTitle: "Вход на ПК с экрана блокировки",
    unlockDesc: "Позволяет разблокировать Windows или Linux прямо со смартфона через зашифрованный канал ECDH P-256 + AES-GCM.",
    pipeStatusLabel: "Служба разблокировки / Пароль",
    installProviderBtn: "Установить Credential Provider (UAC)",
    rollbackProviderBtn: "Откатить провайдер (UAC)",
    revokeBtn: "Отозвать привязку",
    enrollTitle: "Привязка учётной записи по E2E QR",
    enrollDesc: "Укажите пароль вашей учётной записи на ПК один раз — затем отсканируйте сгенерированный QR-код в приложении на телефоне.",
    genEnrollQrBtn: "Создать QR-код привязки",
    filesTitle: "Файлы обмена на ПК",
    openFolder: "Открыть папку",
    noteTitle: "Общая заметка и Сервер",
    noteDesc: "Быстрый текстовый буфер, синхронизированный с телефоном.",
    saveNoteBtn: "Сохранить заметку",
    restartBtn: "Перезапустить сервер",
    serverActive: "Сервер активен",
    waitingPhone: "Ожидание подключения телефона...",
    waitingSub: "Отсканируйте QR слева — статус обновится автоматически",
    phoneConnected: "Телефон на связи!"
  },
  en: {
    tabQr: "QR Pairing",
    tabSettings: "Settings & Network",
    tabUnlock: "Lock Screen Unlock",
    tabPro: "Studio Pro & WoL",
    tabFiles: "Files & Server",
    checkUpdShort: "Updates",
    tlsTitle: "Local HTTPS (PWA + Encryption)",
    pairedDevicesTitle: "Paired Devices",
    pairedDevicesSub: "Each phone receives an individual revocable token instead of reusing the PIN",
    revokeAllBtn: "Revoke All",
    pairedDevicesEmpty: "No paired devices yet — scan the QR code from your phone.",
    revokeOneBtn: "Revoke",
    builderTitle: "Studio Pro Custom Buttons",
    builderDesc: "Create custom buttons for websites, PC apps, or hotkeys — synced to iPhone, Android, and Web PWA.",
    addCustomBtn: "Add Button",
    wolDiagTitle: "Wake-on-LAN Diagnostics & Updates",
    wolDiagDesc: "Check network adapter WoL readiness and Windows Fast Startup state.",
    runWolDiagBtn: "Run WoL Check",
    autofixWolBtn: "Auto-Fix (UAC)",
    updTitle: "PC Phone Remote Updates",
    checkUpdBtn: "Check GitHub",
    doctorTitle: "System Diagnostics (System Doctor / Wayland)",
    doctorDesc: "Checks xdg-desktop-portal (ScreenCast + RemoteDesktop), PipeWire/PulseAudio, screen capture, input tools, loginctl, and polkit.",
    runDoctorBtn: "Run System Doctor",
    doctorIdleHint: "Click Run System Doctor or execute app.py --doctor from a terminal.",
    qrTitle: "Connect Phone via QR Code",
    qrDesc: "Open the phone app and tap Scan QR — PC host, port and PIN import automatically.",
    selectIpHint: "PC Local IP Address (pick your Wi-Fi / LAN adapter):",
    copyLink: "Copy Link",
    openPair: "Open /pair",
    radarTitle: "Connection Radar & Telemetry",
    radarDesc: "Detects QR scans and live requests from your smartphone.",
    secTitle: "PIN, Shared Folder & RDP",
    secDesc: "Unified PIN protects HTTP access and phone lock-screen sign-in.",
    pinLabel: "Unified PIN",
    showPin: "Show PIN",
    generatePin: "Generate PIN",
    openShare: "Open shared folder",
    portLabel: "HTTP Server Port",
    shareDirLabel: "Shared Files Directory",
    saveApply: "Save & Apply",
    sysTitle: "Autostart & Firewall",
    sysDesc: "Manage background startup and local firewall ports with one click.",
    autostartTitle: "Start with System",
    fwTitle: "Firewall Rule (TCP/UDP)",
    openFwBtn: "Open Ports",
    macTitle: "Wake-on-LAN MAC Address",
    unlockTitle: "Lock Screen Sign-In",
    unlockDesc: "Unlock Windows or Linux remotely over E2E encrypted ECDH P-256 + AES-GCM.",
    pipeStatusLabel: "Unlock Service / Enrollment",
    installProviderBtn: "Install Credential Provider (UAC)",
    rollbackProviderBtn: "Rollback Provider (UAC)",
    revokeBtn: "Revoke Enrollment",
    enrollTitle: "Enroll PC Account via E2E QR",
    enrollDesc: "Enter your PC account password once and scan the generated QR code in the phone app.",
    genEnrollQrBtn: "Generate Enrollment QR",
    filesTitle: "Shared PC Files",
    openFolder: "Open Folder",
    noteTitle: "Shared Note & Server",
    noteDesc: "Quick shared clipboard synced with your phone.",
    saveNoteBtn: "Save Note",
    restartBtn: "Restart Server",
    serverActive: "Server Online",
    waitingPhone: "Waiting for phone connection...",
    waitingSub: "Scan the QR code on the left — status updates live",
    phoneConnected: "Phone Connected!"
  },
  uk: {
    tabQr: "QR-підключення",
    tabSettings: "Налаштування та Мережа",
    tabUnlock: "Вхід з екрана",
    tabPro: "Studio Pro і WoL",
    tabFiles: "Файли та Сервер",
    checkUpdShort: "Оновлення",
    tlsTitle: "Локальний HTTPS (PWA + Шифрування)",
    pairedDevicesTitle: "Прив'язані пристрої",
    pairedDevicesSub: "Кожному телефону видається індивідуальний токен замість постійного PIN",
    revokeAllBtn: "Відкликати всі",
    pairedDevicesEmpty: "Поки немає прив'язаних пристроїв — відскануйте QR-код телефоном.",
    revokeOneBtn: "Відкликати",
    builderTitle: "Конструктор кнопок Studio Pro",
    builderDesc: "Створіть власні кнопки запуску сайтів, програм та гарячих клавіш для iPhone, Android і Web PWA.",
    addCustomBtn: "Додати кнопку",
    wolDiagTitle: "Діагностика Wake-on-LAN та Оновлення",
    wolDiagDesc: "Перевірте готовність мережевої карти й Windows до пробудження по мережі.",
    runWolDiagBtn: "Перевірити WoL",
    autofixWolBtn: "Авто-виправлення (UAC)",
    updTitle: "Оновлення PC Phone Remote",
    checkUpdBtn: "Перевірити GitHub",
    doctorTitle: "Системна діагностика (System Doctor / Wayland)",
    doctorDesc: "Перевіряє готовність xdg-desktop-portal (ScreenCast + RemoteDesktop), аудіо, захоплення екрана, вводу, loginctl та polkit.",
    runDoctorBtn: "Запустити діагностику",
    doctorIdleHint: "Натисніть «Запустити діагностику» або запустіть сервер із прапорцем --doctor.",
    qrTitle: "Підключення телефону по QR-коду",
    qrDesc: "Відкрийте додаток на телефоні та натисніть «Сканувати QR» — ПК і PIN додадуться миттєво.",
    selectIpHint: "Локальний IP комп'ютера (оберіть вашу Wi-Fi / LAN мережу):",
    copyLink: "Копіювати посилання",
    openPair: "Сторінка /pair",
    radarTitle: "Радар підключення та Телеметрія",
    radarDesc: "Відстежує сканування QR та запити зі смартфона в реальному часі.",
    secTitle: "PIN-код, папка обміну та RDP",
    secDesc: "Єдиний PIN використовується для доступу до ПК та входу з екрана блокування.",
    pinLabel: "Єдиний PIN-код",
    showPin: "Показувати PIN",
    generatePin: "Згенерувати PIN",
    openShare: "Відкрити папку обміну",
    portLabel: "Порт HTTP-сервера",
    shareDirLabel: "Папка обміну файлами",
    saveApply: "Зберегти й застосувати",
    sysTitle: "Автозапуск та Мережа",
    sysDesc: "Фоновий запуск разом із системою та правила брандмауера в один клік.",
    autostartTitle: "Автозапуск при старті системи",
    fwTitle: "Правило Брандмауера (TCP/UDP)",
    openFwBtn: "Відкрити порти",
    macTitle: "Wake-on-LAN MAC адреса",
    unlockTitle: "Вхід на ПК з екрана блокування",
    unlockDesc: "Розблоковуйте Windows або Linux зі смартфона через шифрований канал ECDH P-256 + AES-GCM.",
    pipeStatusLabel: "Служба розблокування / Прив'язка",
    installProviderBtn: "Встановити Credential Provider (UAC)",
    rollbackProviderBtn: "Відкотити провайдер (UAC)",
    revokeBtn: "Відкликати прив'язку",
    enrollTitle: "Прив'язка акаунта через E2E QR",
    enrollDesc: "Вкажіть пароль облікового запису один раз і відскануйте QR у додатку.",
    genEnrollQrBtn: "Створити QR прив'язки",
    filesTitle: "Файли обміну на ПК",
    openFolder: "Відкрити папку",
    noteTitle: "Спільна нотатка та Сервер",
    noteDesc: "Швидкий буфер обміну, синхронізований з телефоном.",
    saveNoteBtn: "Зберегти нотатку",
    restartBtn: "Перезапустити сервер",
    serverActive: "Сервер активний",
    waitingPhone: "Очікування підключення телефону...",
    waitingSub: "Відскануйте QR ліворуч — статус оновиться автоматично",
    phoneConnected: "Телефон на зв'язку!"
  }
};

let currentLang = localStorage.getItem('pc_desk_lang') || 'ru';
let qrMode = 'android';
let selectedIp = '';
let stateData = null;
let formHydrated = false;
let currentEnrollUri = '';

function t(k) {
  return (I18N[currentLang] && I18N[currentLang][k]) || I18N.ru[k] || k;
}

function setLang(l) {
  currentLang = l;
  document.documentElement.lang = l;
  localStorage.setItem('pc_desk_lang', l);
  document.querySelectorAll('.lang-btn').forEach(b => b.classList.toggle('active', b.dataset.lang === l));
  document.querySelectorAll('[data-i18n]').forEach(el => {
    const key = el.dataset.i18n;
    el.textContent = t(key);
  });
  document.querySelectorAll('[data-label]').forEach(el => {
    el.title = t(el.dataset.label);
    el.setAttribute('aria-label', el.title);
  });
  document.getElementById('serverStatusText').textContent = t('serverActive');
  if (stateData) renderState(stateData, false);
}

function switchTab(name, syncHash = true) {
  const valid = ['qr', 'settings', 'unlock', 'pro', 'files'];
  const tab = valid.includes(name) ? name : 'qr';
  document.querySelectorAll('.nav-tab').forEach(b => {
    const active = b.dataset.tab === tab;
    b.classList.toggle('active', active);
    b.setAttribute('aria-selected', String(active));
  });
  document.querySelectorAll('.tab-panel').forEach(p => p.classList.toggle('active', p.id === 'tab-' + tab));
  if (syncHash && window.location.hash !== '#' + tab) {
    history.pushState(null, '', '#' + tab);
  }
}
window.addEventListener('hashchange', () => {
  switchTab((window.location.hash || '#qr').slice(1), false);
});

function toast(msg, isErr = false) {
  const wrap = document.getElementById('toasts');
  const el = document.createElement('div');
  el.className = 'toast' + (isErr ? ' err' : '');
  el.textContent = msg;
  wrap.appendChild(el);
  setTimeout(() => { el.style.opacity = '0'; setTimeout(() => el.remove(), 260); }, 3200);
}

async function apiPost(payload) {
  const res = await fetch('/api/local/admin', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-Local-Admin': ADMIN_TOKEN
    },
    body: JSON.stringify(payload)
  });
  const data = await res.json();
  if (!res.ok || data.ok === false) {
    throw new Error(data.error || ('HTTP ' + res.status));
  }
  return data;
}

function buildActiveQrData() {
  if (!stateData) return '';
  const host = selectedIp || stateData.selected_host || '127.0.0.1';
  const port = stateData.port || 8765;
  const pin = stateData.pin || '';
  const name = encodeURIComponent(stateData.hostname || 'My PC');
  const mac = encodeURIComponent(stateData.mac || '');
  const scheme = stateData.tls_active ? 'https' : 'http';
  const tlsFp = (stateData.tls_active && stateData.tls && stateData.tls.sha256)
    ? encodeURIComponent(stateData.tls.sha256)
    : '';
  if (qrMode === 'ios') {
    return `${scheme}://${host}:${port}/app?name=${name}&host=${encodeURIComponent(host)}&port=${port}&pin=${encodeURIComponent(pin)}${tlsFp ? '&tls_fp=' + tlsFp : ''}`;
  }
  const hostParam = stateData.tls_active ? `https://${host}:${port}` : host;
  return `pcphone://add?name=${name}&host=${encodeURIComponent(hostParam)}&port=${port}&pin=${encodeURIComponent(pin)}${mac ? '&mac=' + mac : ''}${tlsFp ? '&fp=' + tlsFp + '&tls_fp=' + tlsFp : ''}`;
}

function updateQrImage() {
  const uri = buildActiveQrData();
  if (!uri) return;
  const img = document.getElementById('pairQrImg');
  const url = '/api/local/qr?data=' + encodeURIComponent(uri);
  if (img.dataset.srcUri !== uri) {
    img.dataset.srcUri = uri;
    img.src = url;
  }
}

function setQrMode(mode) {
  qrMode = mode;
  document.getElementById('modeAndroidBtn').classList.toggle('active', mode === 'android');
  document.getElementById('modeIosBtn').classList.toggle('active', mode === 'ios');
  document.getElementById('qrCaption').textContent = mode === 'android'
    ? 'Содержит имя ПК, локальный IP, порт, MAC и PIN-код для автоподключения в Android-приложении.'
    : 'Откройте стандартной камерой iPhone — запустит веб-пульт iOS PWA с авто-входом по PIN.';
  updateQrImage();
}

function selectIp(ip) {
  selectedIp = ip;
  document.querySelectorAll('.ip-pill').forEach(p => {
    const active = p.dataset.ip === ip;
    p.classList.toggle('active', active);
    p.setAttribute('aria-pressed', String(active));
  });
  updateQrImage();
}

function setGauge(ringId, valId, pct) {
  const c = 201.06;
  const clamped = Math.max(0, Math.min(100, Number(pct) || 0));
  document.getElementById(ringId).style.strokeDashoffset = (c - (clamped / 100) * c).toFixed(2);
  document.getElementById(valId).textContent = Math.round(clamped) + '%';
}

function renderState(d, hydrateForms) {
  stateData = d;
  document.getElementById('osBadge').textContent = (d.os || 'pc').toUpperCase();
  document.getElementById('hostSub').textContent = `${d.hostname || 'PC'} · :${d.port || 8765} · ${(d.selected_host || '127.0.0.1')}`;
  document.getElementById('qrPinText').textContent = d.pin ? d.pin : 'не задан';

  if (!selectedIp || !(d.ips || []).includes(selectedIp)) {
    selectedIp = d.selected_host || (d.ips && d.ips[0]) || '127.0.0.1';
  }
  const pillsWrap = document.getElementById('ipPills');
  const ips = d.ips?.length ? d.ips : [selectedIp];
  if (pillsWrap.children.length !== ips.length ||
      ips.some((ip, i) => pillsWrap.children[i].dataset.ip !== ip)) {
    pillsWrap.replaceChildren(...ips.map(ip => {
      const btn = document.createElement('button');
      btn.className = 'ip-pill';
      btn.dataset.ip = ip;
      btn.textContent = ip;
      btn.onclick = () => selectIp(ip);
      return btn;
    }));
  }
  selectIp(selectedIp);

  // Radar
  const lc = d.last_client_seen;
  const radarBox = document.getElementById('radarBox');
  if (lc && lc.ago_sec !== undefined && lc.ago_sec < 15) {
    radarBox.classList.add('connected');
    document.getElementById('radarTitleText').textContent = `${t('phoneConnected')} (${lc.ip})`;
    document.getElementById('radarSubText').textContent = `Последний запрос ${lc.path || '/'} · ${lc.ago_sec.toFixed(1)} сек назад`;
  } else {
    radarBox.classList.remove('connected');
    document.getElementById('radarTitleText').textContent = t('waitingPhone');
    document.getElementById('radarSubText').textContent = lc && lc.ip
      ? `Последний клиент: ${lc.ip} (${Math.round(lc.ago_sec)} сек назад)`
      : t('waitingSub');
  }

  // Telemetry gauges
  const tel = d.telemetry || {};
  setGauge('cpuRing', 'cpuVal', tel.cpu_percent);
  setGauge('ramRing', 'ramVal', tel.memory_percent);
  setGauge('diskRing', 'diskVal', tel.disk_percent);
  if (tel.memory_total_gb) {
    document.getElementById('ramLbl').textContent = `RAM (${tel.memory_used_gb}/${tel.memory_total_gb}G)`;
  }

  renderPairedDevices(d.paired_devices || []);

  // Settings form hydration once
  if (hydrateForms && !formHydrated) {
    formHydrated = true;
    document.getElementById('cfgPin').value = d.pin || '';
    document.getElementById('cfgPort').value = d.port || 8765;
    document.getElementById('cfgShareDir').value = d.share_dir || '';
    document.getElementById('cfgRdpHost').value = d.rdp_host || '';
    document.getElementById('cfgRdpPort').value = d.rdp_port || 3389;
    document.getElementById('cfgRdpUser').value = d.rdp_username || '';
    document.getElementById('cfgRdpGw').value = d.rdp_gateway || '';
    document.getElementById('sharedNoteBox').value = d.note || '';
    if (d.rdp_username) document.getElementById('enrUser').value = d.rdp_username;
  }

  // Autostart & Network
  const autoBtn = document.getElementById('autostartToggleBtn');
  autoBtn.textContent = d.autostart_enabled ? 'Включён (Выкл)' : 'Выключен (Включить)';
  autoBtn.className = 'btn ' + (d.autostart_enabled ? 'btn-success' : 'btn-primary');
  document.getElementById('autostartMethodText').textContent = d.autostart_method || 'Task Scheduler / systemd';
  document.getElementById('macValueText').textContent = d.mac || 'Не найден';
  if (d.app_version) document.getElementById('verBadge').textContent = 'v' + d.app_version;

  // TLS & Pro Custom Buttons
  const tlsBtn = document.getElementById('tlsToggleBtn');
  const certLink = document.getElementById('tlsCertLink');
  const tlsSub = document.getElementById('tlsSubText');
  if (tlsBtn) {
    tlsBtn.textContent = d.https_enabled ? (d.tls_active ? 'HTTPS активен (Выкл)' : 'HTTPS включён (Рестарт)') : 'Включить HTTPS';
    tlsBtn.className = 'btn ' + (d.https_enabled ? 'btn-success' : '');
  }
  if (tlsSub && d.tls) {
    const fpShort = d.tls.sha256 ? `SHA-256: ${d.tls.sha256.slice(0, 12)}…${d.tls.sha256.slice(-8)}` : '';
    if (d.tls.pending_restart) {
      tlsSub.textContent = `Сертификат перевыпущен под новый LAN IP (${fpShort}) — перезапустите сервер`;
    } else if (d.tls.auto_renewed && fpShort) {
      tlsSub.textContent = `Сертификат обновлён (${d.tls.renew_reason || 'auto'}) · ${fpShort}`;
    } else if (fpShort) {
      tlsSub.textContent = `${d.tls_active ? 'Активен' : 'Готов'} · ${fpShort}`;
    }
  }
  if (certLink && d.tls && d.tls.cert_exists) certLink.style.display = 'inline-flex';
  if (hydrateForms) {
    renderCustomButtons(d.custom_buttons || []);
    renderScriptsCatalog(d.scripts_catalog || []);
    const hkSel = document.getElementById('cbHotkeySelect');
    if (hkSel && d.hotkeys) {
      hkSel.innerHTML = d.hotkeys.map(h => `<option value="${escapeHtml(h)}">${escapeHtml(h)}</option>`).join('');
    }
  }
  renderAuditFeed(d.audit_events || []);
  document.getElementById('wolAutofixBtn').style.display = d.os === 'linux' ? 'none' : 'inline-flex';

  // Unlock tab
  const instBadge = document.getElementById('unlockInstalledBadge');
  instBadge.textContent = d.unlock_provider_installed ? 'Установлен' : 'Не установлен';
  instBadge.className = 'badge ' + (d.unlock_provider_installed ? 'badge-ok' : 'badge-warn');
  document.getElementById('unlockModuleSub').textContent = d.unlock_provider_details || (d.os === 'linux' ? 'Native logind / PAM' : 'PhoneUnlockProvider.dll');

  const enrBadge = document.getElementById('unlockEnrolledBadge');
  enrBadge.textContent = d.unlock_enrolled ? 'Привязан' : (d.pipe_running ? 'Служба готова' : 'Ожидает настройки');
  enrBadge.className = 'badge ' + (d.unlock_enrolled ? 'badge-ok' : 'badge-warn');
  document.getElementById('unlockEnrolledSub').textContent = d.os === 'windows'
    ? (d.pipe_running ? 'Named Pipe PhoneUnlockService активен' : 'Служба PhoneUnlockService не запущена')
    : 'Нативный DBus / loginctl / polkit';
  document.getElementById('windowsUnlockInstallRow').style.display = d.os === 'linux' ? 'none' : 'flex';

  // Files & Uptime
  document.getElementById('shareDirSummary').textContent = d.share_dir || '';
  const filesWrap = document.getElementById('filesList');
  filesWrap.innerHTML = '';
  if (!d.files || !d.files.length) {
    filesWrap.innerHTML = '<div class="muted" style="padding:12px 4px">Папка пока пуста — отправляйте файлы с телефона или с ПК.</div>';
  } else {
    d.files.slice(0, 40).forEach(f => {
      const row = document.createElement('div');
      row.className = 'file-item';
      const kb = f.size >= 1048576 ? (f.size / 1048576).toFixed(1) + ' MB' : Math.max(1, Math.round(f.size / 1024)) + ' KB';
      row.innerHTML = `<span style="overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${escapeHtml(f.name)}</span><span class="file-size">${kb}</span>`;
      filesWrap.appendChild(row);
    });
  }
  const up = d.server_uptime_sec || 0;
  const mins = Math.floor(up / 60);
  const secs = Math.floor(up % 60);
  document.getElementById('uptimeText').textContent = `Время работы сервера: ${mins}м ${secs}с · Python HTTP :${d.port || 8765}`;
}

function escapeHtml(s) {
  return String(s).replace(/[&<>"']/g, m => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[m]));
}

async function pollState(hydrate = false) {
  try {
    const res = await fetch('/api/local/admin', { headers: { 'X-Local-Admin': ADMIN_TOKEN } });
    if (!res.ok) return;
    const d = await res.json();
    renderState(d, hydrate);
  } catch (e) {}
}

function copyPairUri() {
  const uri = buildActiveQrData();
  if (!uri) return;
  navigator.clipboard.writeText(uri).then(() => toast('Ссылка скопирована в буфер обмена')).catch(() => toast(uri));
}

function openPairWeb() {
  const host = selectedIp || (stateData && stateData.selected_host) || '127.0.0.1';
  const port = (stateData && stateData.port) || 8765;
  const scheme = (stateData && stateData.tls_active) ? 'https' : 'http';
  window.open(`${scheme}://${host}:${port}/pair`, '_blank');
}

function togglePinEye() {
  const el = document.getElementById('cfgPin');
  el.type = el.type === 'password' ? 'text' : 'password';
  document.getElementById('cfgPinVisibility').setAttribute('aria-pressed', String(el.type === 'text'));
}

function randomizePin() {
  const digits = Math.floor(100000 + Math.random() * 900000);
  const el = document.getElementById('cfgPin');
  el.value = String(digits);
  if (el.type === 'password') togglePinEye();
  toast('Сгенерирован новый PIN — нажмите «Сохранить и применить»');
}

async function saveSettings() {
  try {
    await apiPost({
      action: 'save_config',
      pin: document.getElementById('cfgPin').value.trim(),
      port: Number(document.getElementById('cfgPort').value) || 8765,
      share_dir: document.getElementById('cfgShareDir').value.trim(),
      rdp_host: document.getElementById('cfgRdpHost').value.trim(),
      rdp_port: Number(document.getElementById('cfgRdpPort').value) || 3389,
      rdp_username: document.getElementById('cfgRdpUser').value.trim(),
      rdp_gateway: document.getElementById('cfgRdpGw').value.trim()
    });
    toast('Настройки сохранены и применены');
    pollState(false);
  } catch (e) { toast(e.message, true); }
}

async function toggleAutostart() {
  try {
    const target = !(stateData && stateData.autostart_enabled);
    const res = await apiPost({ action: 'set_autostart', enabled: target });
    toast(res.message || (target ? 'Автозапуск включён' : 'Автозапуск отключён'));
    pollState(false);
  } catch (e) { toast(e.message, true); }
}

async function openFirewall() {
  try {
    const res = await apiPost({ action: 'open_firewall', port: (stateData && stateData.port) || 8765 });
    toast(res.message || 'Порты открыты в брандмауэре');
  } catch (e) { toast(e.message, true); }
}

async function installUnlockProvider() {
  try {
    toast('Запуск установки Credential Provider (подтвердите UAC)...');
    const res = await apiPost({ action: 'install_unlock_provider' });
    toast(res.message || 'Установка запущена');
    setTimeout(() => pollState(false), 1800);
  } catch (e) { toast(e.message, true); }
}

async function rollbackUnlockProvider() {
  if (!confirm('Откатить Windows Credential Provider и остановить службу разблокировки?')) return;
  try {
    toast('Запуск отката Credential Provider (подтвердите UAC)...');
    const res = await apiPost({ action: 'rollback_unlock_provider' });
    toast(res.message || 'Откат запущен');
    setTimeout(() => pollState(false), 1800);
  } catch (e) { toast(e.message, true); }
}

async function beginEnroll() {
  const password = document.getElementById('enrPass').value;
  if (!password) { toast('Введите пароль учётной записи ПК', true); return; }
  try {
    const res = await apiPost({
      action: 'enroll_begin',
      domain: document.getElementById('enrDomain').value.trim() || '.',
      username: document.getElementById('enrUser').value.trim(),
      password: password,
      host: selectedIp || (stateData && stateData.selected_host) || ''
    });
    currentEnrollUri = res.qr_uri || '';
    document.getElementById('enrollQrImg').src = '/api/local/qr?data=' + encodeURIComponent(currentEnrollUri);
    document.getElementById('enrollQrResult').style.display = 'block';
    document.getElementById('enrPass').value = '';
    toast('QR-код привязки сформирован');
    pollState(false);
  } catch (e) { toast(e.message, true); }
}

function copyEnrollUri() {
  if (!currentEnrollUri) return;
  navigator.clipboard.writeText(currentEnrollUri).then(() => toast('Код привязки скопирован'));
}

async function revokeEnroll() {
  if (!confirm('Отозвать привязку входа со смартфона?')) return;
  try {
    await apiPost({ action: 'enroll_revoke' });
    toast('Привязка отозвана');
    pollState(false);
  } catch (e) { toast(e.message, true); }
}

async function openSharedFolder() {
  try {
    await apiPost({ action: 'open_shared_folder' });
  } catch (e) { toast(e.message, true); }
}

async function saveNote() {
  try {
    await apiPost({ action: 'note_set', text: document.getElementById('sharedNoteBox').value });
    toast('Заметка синхронизирована');
  } catch (e) { toast(e.message, true); }
}

let customButtonsCache = [];

function renderCustomButtons(list) {
  customButtonsCache = Array.isArray(list) ? list.slice() : [];
  const wrap = document.getElementById('customButtonsList');
  if (!wrap) return;
  if (!customButtonsCache.length) {
    wrap.innerHTML = '<div class="muted" style="padding:10px 4px">Своих кнопок пока нет — добавьте первую ниже.</div>';
    return;
  }
  wrap.innerHTML = customButtonsCache.map((b, i) => `
    <div class="file-item">
      <span style="overflow:hidden;text-overflow:ellipsis;white-space:nowrap"><b>${escapeHtml(b.label)}</b> <span class="muted">(${escapeHtml(b.kind)}: ${escapeHtml(b.target)})</span></span>
      <div style="display:flex;gap:6px;flex-shrink:0">
        <button class="btn" style="padding:6px 10px;font-size:12px" aria-label="Запустить ${escapeHtml(b.label)}" title="Тест" onclick="testCustomBtn('${escapeHtml(b.id)}')"><svg width="14" height="14" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><polygon points="6 4 20 12 6 20 6 4"/></svg></button>
        <button class="btn btn-danger" style="padding:6px 10px;font-size:12px" aria-label="Удалить ${escapeHtml(b.label)}" title="Удалить" onclick="deleteCustomBtn(${i})"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M3 6h18"/><path d="M8 6V4h8v2"/><path d="M6 6l1 14h10l1-14"/></svg></button>
      </div>
    </div>`).join('');
}

function onCustomKindChange() {
  const k = document.getElementById('cbKind').value;
  document.getElementById('cbTargetTextWrap').style.display = k === 'hotkey' ? 'none' : 'block';
  document.getElementById('cbHotkeyWrap').style.display = k === 'hotkey' ? 'block' : 'none';
}

async function addCustomButton() {
  const icon = (document.getElementById('cbIcon').value || '>').trim();
  const label = document.getElementById('cbLabel').value.trim();
  const kind = document.getElementById('cbKind').value;
  const target = kind === 'hotkey'
    ? document.getElementById('cbHotkeySelect').value
    : document.getElementById('cbTarget').value.trim();
  if (!label || !target) { toast('Укажите название и цель', true); return; }
  const next = customButtonsCache.concat([{ id: 'btn_' + Date.now(), icon, label, kind, target }]);
  try {
    const res = await apiPost({ action: 'custom_buttons_save', buttons: next });
    renderCustomButtons(res.buttons || next);
    document.getElementById('cbLabel').value = '';
    if (kind !== 'hotkey') document.getElementById('cbTarget').value = '';
    toast(res.message || 'Кнопка добавлена');
  } catch (e) { toast(e.message, true); }
}

async function deleteCustomBtn(idx) {
  const item = customButtonsCache[idx];
  const label = item ? item.label : 'кнопку';
  if (!confirm('Удалить кнопку «' + label + '»?')) return;
  const next = customButtonsCache.filter((_, i) => i !== idx);
  try {
    const res = await apiPost({ action: 'custom_buttons_save', buttons: next });
    renderCustomButtons(res.buttons || next);
    toast('Кнопка удалена');
  } catch (e) { toast(e.message, true); }
}

async function testCustomBtn(id) {
  try {
    const res = await apiPost({ action: 'custom_button_test', id });
    toast(res.message || 'Выполнено');
  } catch (e) { toast(e.message, true); }
}

async function diagnoseWol() {
  const wrap = document.getElementById('wolChecksWrap');
  wrap.innerHTML = '<div class="muted">Проверка сетевых адаптеров...</div>';
  try {
    const res = await apiPost({ action: 'wol_diagnose' });
    const checks = res.checks || [];
    wrap.innerHTML = checks.map(c => `
      <div class="toggle-row" style="margin-bottom:0">
        <div>
          <div style="font-weight:700;font-size:13.5px">${escapeHtml(c.title)}</div>
          <div class="muted" style="font-size:12px">${escapeHtml(c.value || '')}</div>
          ${!c.ok && c.hint ? `<div style="font-size:12px;color:var(--warning);margin-top:3px">${escapeHtml(c.hint)}</div>` : ''}
        </div>
        <span class="badge ${c.ok ? 'badge-ok' : 'badge-warn'}">${c.ok ? 'OK' : 'Fix'}</span>
      </div>`).join('') || '<div class="muted">Нет проверок</div>';
  } catch (e) { wrap.innerHTML = `<div class="muted" style="color:var(--danger)">${escapeHtml(e.message)}</div>`; }
}

async function autofixWol() {
  try {
    const res = await apiPost({ action: 'wol_autofix' });
    toast(res.message || 'Авто-исправление запущено');
    setTimeout(diagnoseWol, 2200);
  } catch (e) { toast(e.message, true); }
}

async function diagnoseSystem() {
  const wrap = document.getElementById('doctorChecksWrap');
  const badge = document.getElementById('doctorSessionBadge');
  if (!wrap) return;
  wrap.innerHTML = '<div class="muted">Проверка окружения системы...</div>';
  try {
    const res = await apiPost({ action: 'system_doctor' });
    if (badge) {
      const label = ((res.session_type || res.os || 'pc').toUpperCase()) + (res.desktop ? ' · ' + res.desktop : '');
      badge.textContent = label;
      badge.className = 'badge ' + (res.all_ok ? 'badge-ok' : 'badge-warn');
    }
    const checks = res.checks || [];
    wrap.innerHTML = checks.map(c => `
      <div class="toggle-row" style="margin-bottom:0">
        <div style="min-width:0;flex:1">
          <div style="font-weight:700;font-size:13.5px">${escapeHtml(c.title)}</div>
          <div class="muted" style="font-size:12px;word-break:break-word">${escapeHtml(c.value || '')}</div>
          ${!c.ok && c.hint ? `<div style="font-size:11.5px;color:var(--warning);margin-top:4px;font-family:ui-monospace,Consolas,monospace;word-break:break-word">${escapeHtml(c.hint)}</div>` : ''}
        </div>
        <span class="badge ${c.ok ? 'badge-ok' : 'badge-warn'}">${c.ok ? 'OK' : 'Fix'}</span>
      </div>`).join('') || '<div class="muted">Нет проверок</div>';
  } catch (e) {
    wrap.innerHTML = `<div class="muted" style="color:var(--danger)">${escapeHtml(e.message)}</div>`;
  }
}

async function checkUpdates() {
  const lbl = document.getElementById('updStatusText');
  if (lbl) lbl.textContent = 'Проверка GitHub Releases...';
  try {
    const res = await apiPost({ action: 'check_updates' });
    if (res.update_available) {
      toast(`Доступна версия v${res.latest_version}`);
      if (lbl) {
        lbl.innerHTML = `<span style="color:var(--success);font-weight:700">Доступна v${escapeHtml(res.latest_version)}</span> · <button class="btn btn-primary" style="padding:4px 10px;font-size:12px" onclick="applyVerifiedUpdate()">Обновить в 1 клик (SHA-256)</button> · <a href="${escapeHtml(res.installer_url || res.release_url)}" target="_blank" style="color:var(--accent-2)">Скачать вручную</a>`;
      }
    } else {
      toast(`У вас актуальная версия v${res.current_version}`);
      if (lbl) lbl.textContent = `Установлена актуальная версия v${res.current_version}`;
    }
  } catch (e) {
    toast(e.message, true);
    if (lbl) lbl.textContent = 'Ошибка проверки: ' + e.message;
  }
}

async function applyVerifiedUpdate() {
  const lbl = document.getElementById('updStatusText');
  if (lbl) lbl.textContent = 'Загрузка установщика и проверка подписи SHA256SUMS.txt...';
  try {
    const res = await apiPost({ action: 'apply_update' });
    toast(res.message || 'Обновление запущено');
    if (lbl) lbl.textContent = res.message || 'Обновление запущено';
  } catch (e) {
    toast(e.message, true);
    if (lbl) lbl.textContent = 'Ошибка обновления: ' + e.message;
  }
}

async function toggleTls(regen) {
  try {
    const currently = Boolean(stateData && stateData.https_enabled);
    const target = regen ? true : !currently;
    const res = await apiPost({ action: 'tls_toggle', enabled: target, regen: Boolean(regen) });
    toast(res.message || 'Сохранено');
    pollState(false);
  } catch (e) { toast(e.message, true); }
}

function formatAgo(sec) {
  const s = Math.max(0, Number(sec) || 0);
  if (s < 60) return `${s} сек назад`;
  if (s < 3600) return `${Math.floor(s / 60)} мин назад`;
  if (s < 86400) return `${Math.floor(s / 3600)} ч назад`;
  return `${Math.floor(s / 86400)} дн назад`;
}

function renderPairedDevices(list) {
  const wrap = document.getElementById('pairedDevicesList');
  const allBtn = document.getElementById('revokeAllDevicesBtn');
  if (!wrap) return;
  if (allBtn) allBtn.style.display = list.length > 1 ? 'inline-flex' : 'none';
  if (!list.length) {
    wrap.innerHTML = `<div class="muted" style="font-size:12.5px;padding:6px 0">${escapeHtml(t('pairedDevicesEmpty'))}</div>`;
    return;
  }
  wrap.innerHTML = list.map(dev => {
    const plat = String(dev.platform || 'phone').toUpperCase();
    const ip = dev.last_ip ? `${dev.last_ip} · ` : '';
    return `<div class="file-item">
      <div style="min-width:0;flex:1">
        <div style="font-weight:600;font-size:13px;display:flex;align-items:center;gap:6px">
          <span style="overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${escapeHtml(dev.name || 'Phone')}</span>
          <span class="badge" style="font-size:10.5px;padding:2px 7px">${escapeHtml(plat)}</span>
        </div>
        <div class="muted" style="font-size:11.5px">${escapeHtml(ip + formatAgo(dev.ago_sec))}</div>
      </div>
      <button class="btn btn-danger" style="padding:5px 10px;font-size:12px" aria-label="${escapeHtml(t('revokeOneBtn') + ' ' + (dev.name || ''))}" data-dev-id="${escapeHtml(dev.device_id)}" data-dev-name="${escapeHtml(dev.name || 'Phone')}" onclick="revokeDevice(this.dataset.devId, this.dataset.devName)">${escapeHtml(t('revokeOneBtn'))}</button>
    </div>`;
  }).join('');
}

async function revokeDevice(deviceId, deviceName) {
  if (!confirm(`Отозвать доступ для устройства «${deviceName}»?`)) return;
  try {
    const res = await apiPost({ action: 'revoke_device', device_id: deviceId });
    toast(res.message || 'Доступ отозван');
    pollState(false);
  } catch (e) { toast(e.message, true); }
}

async function revokeAllDevices() {
  if (!confirm('Отозвать доступ у всех привязанных телефонов?')) return;
  try {
    const res = await apiPost({ action: 'revoke_all_devices' });
    toast(res.message || 'Все устройства отозваны');
    pollState(false);
  } catch (e) { toast(e.message, true); }
}

async function restartServer() {
  if (!confirm('Перезапустить сервер PC Phone Remote? Текущие подключения на короткое время оборвутся.')) return;
  try {
    await apiPost({ action: 'restart_server' });
    toast('Сервер перезапускается...');
    setTimeout(() => pollState(false), 2000);
  } catch (e) { toast(e.message, true); }
}

function renderScriptsCatalog(list) {
  const wrap = document.getElementById('scriptsCatalogList');
  if (!wrap) return;
  if (!list.length) {
    wrap.innerHTML = '<div class="muted" style="font-size:12.5px;padding:6px 0">Пока нет проверенных скриптов.</div>';
    return;
  }
  wrap.innerHTML = list.map(s => `
    <div class="file-item" style="gap:8px">
      <div style="min-width:0;flex:1">
        <div style="font-weight:600;font-size:13px">${escapeHtml(s.name)}</div>
        <div class="muted" style="font-size:11.5px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${escapeHtml(s.description || s.command)}</div>
      </div>
      <button class="btn" style="padding:5px 9px;font-size:12px" data-sid="${escapeHtml(s.id)}" onclick="testVerifiedScript(this.dataset.sid)">Тест</button>
      <button class="btn btn-danger" style="padding:5px 9px;font-size:12px" data-sid="${escapeHtml(s.id)}" onclick="removeVerifiedScript(this.dataset.sid)">✕</button>
    </div>`).join('');
}

async function addVerifiedScript() {
  const name = (document.getElementById('scName').value || '').trim();
  const description = (document.getElementById('scDesc').value || '').trim();
  const command = (document.getElementById('scCommand').value || '').trim();
  const require_confirm = Boolean(document.getElementById('scConfirm').checked);
  if (!name || !command) { toast('Укажите название и команду', true); return; }
  const cur = Array.isArray(stateData && stateData.scripts_catalog) ? [...stateData.scripts_catalog] : [];
  cur.push({ id: 'sc_' + Date.now().toString(36), name, description, command, require_confirm, timeout_sec: 15 });
  try {
    const res = await apiPost({ action: 'scripts_catalog_save', scripts: cur });
    document.getElementById('scName').value = '';
    document.getElementById('scDesc').value = '';
    document.getElementById('scCommand').value = '';
    if (stateData) stateData.scripts_catalog = res.scripts_catalog || cur;
    renderScriptsCatalog(res.scripts_catalog || cur);
    toast(res.message || 'Скрипт добавлен');
  } catch (e) { toast(e.message, true); }
}

async function removeVerifiedScript(id) {
  const cur = Array.isArray(stateData && stateData.scripts_catalog) ? stateData.scripts_catalog.filter(s => s.id !== id) : [];
  try {
    const res = await apiPost({ action: 'scripts_catalog_save', scripts: cur });
    if (stateData) stateData.scripts_catalog = res.scripts_catalog || cur;
    renderScriptsCatalog(res.scripts_catalog || cur);
    toast('Скрипт удалён');
  } catch (e) { toast(e.message, true); }
}

async function testVerifiedScript(id) {
  try {
    const res = await apiPost({ action: 'script_test', id });
    toast(res.ok ? `OK (rc=${res.exit_code})` : `Ошибка (rc=${res.exit_code}): ${res.stderr || ''}`, !res.ok);
  } catch (e) { toast(e.message, true); }
}

function renderAuditFeed(events) {
  const wrap = document.getElementById('auditFeedList');
  if (!wrap) return;
  if (!events.length) {
    wrap.innerHTML = '<div class="muted" style="font-size:12.5px;padding:6px 0">Журнал пока пуст.</div>';
    return;
  }
  wrap.innerHTML = events.slice(0, 40).map(ev => {
    const tsStr = ev.ts ? new Date(ev.ts * 1000).toLocaleTimeString() : '';
    const stColor = ev.ok ? 'var(--success)' : 'var(--danger)';
    return `<div class="file-item" style="align-items:flex-start;gap:8px">
      <div style="min-width:0;flex:1">
        <div style="font-size:12.5px;font-weight:600;color:${stColor}">${escapeHtml(ev.action)} · ${escapeHtml(ev.actor || 'Device')}</div>
        <div class="muted" style="font-size:11.5px;overflow-wrap:anywhere">${escapeHtml([ev.platform, ev.ip, ev.detail].filter(Boolean).join(' · '))}</div>
      </div>
      <span class="file-size" style="white-space:nowrap">${escapeHtml(tsStr)}</span>
    </div>`;
  }).join('');
}

async function clearAuditFeed() {
  if (!confirm('Очистить локальный журнал аудита безопасности?')) return;
  try {
    await apiPost({ action: 'audit_clear' });
    renderAuditFeed([]);
    toast('Журнал очищен');
  } catch (e) { toast(e.message, true); }
}

setLang(currentLang);
switchTab((window.location.hash || '#qr').slice(1), false);
pollState(true);
setInterval(() => pollState(false), 1500);
