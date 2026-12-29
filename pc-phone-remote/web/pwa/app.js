let isAuthed = Boolean(window.__PCPR_BOOT__ && window.__PCPR_BOOT__.authed);
    let hostOs = (window.__PCPR_BOOT__ && window.__PCPR_BOOT__.os) || "windows";
    let activeTab = 0;
    let lastStatus = null;
    let activeMonitor = 0;
    let tapButtonMode = 'left';
    let liveStreamOn = false;
    let liveFallbackTimer = null;
    let knownMonitors = [];
    let lang = localStorage.getItem('pcpr_lang') || 'ru';
    const TR = {
      ru: { nav:['Пульт','Студия','Обмен','Настройки'], tip0:'Подсказка: управляйте яркостью, выключайте монитор без сна или откройте Микшер приложений.', tip1:'Подсказка: смотрите экран ПК, тапайте по картинке и печатайте текст сразу в активное окно.', connOk:'На связи', locked:'Сессия заблокирована', unlocked:'Сессия активна', connect:'Подключиться' },
      uk: { nav:['Пульт','Студія','Обмін','Налаштування'], tip0:'Підказка: керуйте яскравістю, вимикайте екран без сну або відкрийте Мікшер програм.', tip1:'Підказка: дивіться екран ПК, натискайте по зображенню та вводьте текст у вікно.', connOk:'На звʼязку', locked:'Сесія заблокована', unlocked:'Сесія активна', connect:'Підключитися' },
      en: { nav:['Remote','Studio','Transfer','Settings'], tip0:'Tip: Adjust brightness, turn off the display without sleep, or open the App Volume Mixer.', tip1:'Tip: View your PC screen, tap directly on the image, and type into the focused window.', connOk:'Connected', locked:'Session locked', unlocked:'Session active', connect:'Connect' }
    };

    if (localStorage.getItem('pcpr_theme') === 'light') document.body.classList.add('light');
    if ('serviceWorker' in navigator) { navigator.serviceWorker.register('/sw.js').catch(() => {}); }

    function applyTranslations() {
      const t = TR[lang] || TR.ru;
      document.getElementById('refreshFilesBtn').textContent = {ru:'Обновить список', uk:'Оновити список', en:'Refresh files'}[lang] || 'Обновить список';
      for (let i = 0; i < 4; i++) document.getElementById('nav'+i+'Lbl').textContent = t.nav[i];
      document.getElementById('tip0Txt').textContent = t.tip0;
      document.getElementById('tip1Txt').textContent = t.tip1;
      document.getElementById('loginBtn').textContent = t.connect;
      ['0','1'].forEach(k => {
        const el = document.getElementById('tip'+k);
        if (!localStorage.getItem('pcpr_tip_dismissed_'+k)) el.classList.remove('hidden');
        else el.classList.add('hidden');
      });
    }
    function setLang(l) { lang = l; localStorage.setItem('pcpr_lang', l); applyTranslations(); }
    function dismissTip(k) { localStorage.setItem('pcpr_tip_dismissed_'+k, '1'); document.getElementById('tip'+k).classList.add('hidden'); }
    function resetOnboardingTips() { ['0','1'].forEach(k => localStorage.removeItem('pcpr_tip_dismissed_'+k)); applyTranslations(); setBanner('Подсказки включены', 'var(--ok)'); }

    function setBanner(msg, color) {
      const el = document.getElementById('bannerStrip');
      el.textContent = msg;
      el.style.color = color || 'var(--muted)';
    }

    function toggleTheme() {
      document.body.classList.toggle('light');
      const isL = document.body.classList.contains('light');
      localStorage.setItem('pcpr_theme', isL ? 'light' : 'dark');
      document.getElementById('themeIconBtn').innerHTML = `<svg class="ico ico-lg"><use href="#${isL ? 'ico-sun' : 'ico-sleep'}"/></svg>`;
    }

    function switchTab(idx) {
      activeTab = idx;
      for (let i = 0; i < 4; i++) {
        document.getElementById('tab'+i).classList.toggle('hidden', i !== idx);
        const nav = document.getElementById('nav'+i);
        nav.classList.toggle('active', i === idx);
        if (i === idx) nav.setAttribute('aria-current', 'true');
        else nav.removeAttribute('aria-current');
      }
      if (idx !== 1 && liveStreamOn) toggleLiveStream(false);
      if (idx === 1) { loadCustomDeck(); loadVerifiedScripts(); }
      if (idx === 2) { loadFiles(); loadNote(); }
      if (idx === 3) { loadPwaAudit(); }
    }

    function pwaDeviceId() {
      let id = '';
      try { id = localStorage.getItem('pcpr_pwa_device_id') || ''; } catch (e) {}
      if (!id) {
        id = (window.crypto && crypto.randomUUID)
          ? crypto.randomUUID()
          : ('pwa-' + Math.random().toString(36).slice(2) + Date.now().toString(36));
        try { localStorage.setItem('pcpr_pwa_device_id', id); } catch (e) {}
      }
      return id;
    }

    async function doLogin(overridePin) {
      const pin = (typeof overridePin === 'string' ? overridePin : document.getElementById('loginPin').value).trim();
      const err = document.getElementById('loginErr');
      err.textContent = '';
      if (!pin) return;
      const devName = /iPhone|iPad|iPod/i.test(navigator.userAgent) ? 'Safari iPhone/iPad' : 'Web PWA';
      const formBody = 'pin=' + encodeURIComponent(pin)
        + '&device_id=' + encodeURIComponent(pwaDeviceId())
        + '&device_name=' + encodeURIComponent(devName)
        + '&platform=pwa';
      try {
        const res = await fetch('/login', {
          method: 'POST',
          headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
          body: formBody
        });
        if (!res.ok) { err.textContent = 'Неверный PIN-код'; return; }
        isAuthed = true;
        initAuthedView();
      } catch (e) { err.textContent = 'Ошибка соединения с ПК'; }
    }

    async function rpc(payload, announce = true) {
      if (announce) setBanner('Отправка...', 'var(--warn)');
      const res = await fetch('/api/v2', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload)
      });
      const data = await res.json();
      if (res.status === 401) { isAuthed = false; showLoginView(); throw new Error('Not authenticated'); }
      if (!res.ok) {
        if (announce) setBanner(data.message || 'Ошибка', 'var(--danger)');
        throw new Error(data.message || 'RPC Error');
      }
      if (announce) setBanner('Готово', 'var(--ok)');
      return data;
    }

    async function refreshAll() {
      try {
        const st = await rpc({ action: 'status' });
        lastStatus = st;
        hostOs = st.os || hostOs;
        document.getElementById('pcNameLbl').textContent = st.hostname || 'My PC';
        const connIco = document.getElementById('connIco');
        connIco.setAttribute('class', 'ico status-ico ' + (st.locked ? 'warn' : 'ok'));
        document.getElementById('connIcoUse').setAttribute('href', st.locked ? '#ico-lock' : '#ico-shield');
        const t = TR[lang] || TR.ru;
        document.getElementById('connSubLbl').textContent = t.connOk + ' · ' + (hostOs === 'linux' ? 'Linux' : 'Windows');
        document.getElementById('sessionBadgeLbl').textContent = st.locked ? t.locked : t.unlocked;
        if (st.uptime) document.getElementById('uptimeLbl').textContent = Math.floor(st.uptime/3600) + 'ч';
        setRing('cpuRing', Math.round(st.cpu || 0));
        setRing('ramRing', Math.round(st.ram || 0));
        setRing('diskRing', st.battery != null ? Math.round(st.battery) : Math.round(st.disk || 0));
        document.getElementById('lblDisk').textContent = st.battery != null ? 'Battery' : 'Disk';
        refreshBrightness();
      } catch (e) {
        document.getElementById('connDot').className = 'dot';
        document.getElementById('connSubLbl').textContent = 'Нет связи с ПК';
        setBanner('Не удалось обновить статус: ' + (e.message || 'ошибка сети'), 'var(--danger)');
      }
    }

    async function refreshBrightness() {
      try {
        const d = await rpc({ action: 'display.status' });
        document.getElementById('brightSliderWrap').style.display = d.supported ? 'block' : 'none';
        if (d.supported && d.brightness != null) {
          document.getElementById('brightRange').value = d.brightness;
          document.getElementById('brightPctLbl').textContent = d.brightness + '%';
        } else {
          document.getElementById('brightPctLbl').textContent = 'DDC недоступен';
        }
      } catch (e) {
        document.getElementById('brightPctLbl').textContent = 'Ошибка яркости';
      }
    }
    function setBrightness(val) { rpc({ action: 'display.brightness', brightness: Number(val) }); }

    function setRing(id, pct) {
      const el = document.getElementById(id);
      el.style.setProperty('--p', Math.max(0, Math.min(100, pct)));
      el.textContent = pct + '%';
    }

    function sendCmd(command) { rpc({ action: 'command', command }).then(() => refreshAll()); }
    function sendMedia(key) { rpc({ action: 'media', key }); }
    function runScene(scene) { rpc({ action: 'scenes.run', scene }); }
    function runDeck(macro) { rpc({ action: 'deck.run', macro }); }
    function tpClick(button) { rpc({ action: 'touchpad', mode: 'click', button }); }
    function tpScroll(delta) { rpc({ action: 'touchpad', mode: 'scroll', delta }); }
    function sendHotkey(hotkey) { rpc({ action: 'keyboard.hotkey', hotkey }); }
    function sendWol() { rpc({ action: 'wol.wake', mac: lastStatus?.mac || '' }); }

    function setTapBtn(mode) {
      tapButtonMode = mode;
      document.getElementById('tapBtnLeft').classList.toggle('active-seg', mode === 'left');
      document.getElementById('tapBtnRight').classList.toggle('active-seg', mode === 'right');
      document.getElementById('tapBtnDouble').classList.toggle('active-seg', mode === 'double');
    }

    async function captureOnce(keepLive) {
      if (liveStreamOn && !keepLive) toggleLiveStream(false);
      const res = await rpc({ action: 'screen.capture', monitor: activeMonitor, max_width: 960, quality: 60 }, !keepLive);
      const img = document.getElementById('screenImg');
      img.onerror = null;
      img.src = 'data:image/jpeg;base64,' + res.image_b64;
      document.getElementById('screenTapBtn').classList.remove('hidden');
      document.getElementById('screenPlaceholder').classList.add('hidden');
      knownMonitors = res.monitors || [];
      renderMonitorPills(knownMonitors);
    }

    function renderMonitorPills(monitors) {
      const wrap = document.getElementById('monitorPills');
      if (!monitors.length) { wrap.innerHTML = ''; return; }
      wrap.innerHTML = monitors.map(m =>
        `<button class="chip" style="${m.id === activeMonitor ? 'border-color:var(--accent);color:var(--accent);' : ''}" onclick="selectMonitor(${m.id})">${m.name} (${m.width}×${m.height})</button>`
      ).join('');
    }

    function mjpgStreamUrl(monId) {
      return '/api/screen.mjpg?monitor=' + monId + '&fps=8&q=58&w=960&t=' + Date.now();
    }

    function stopLiveFallback() {
      if (liveFallbackTimer) {
        clearInterval(liveFallbackTimer);
        liveFallbackTimer = null;
      }
    }

    function startMjpgOnImg(img) {
      stopLiveFallback();
      img.onerror = () => {
        if (!liveStreamOn) return;
        img.onerror = null;
        stopLiveFallback();
        captureOnce(true).catch(() => {});
        liveFallbackTimer = setInterval(() => {
          if (!liveStreamOn) { stopLiveFallback(); return; }
          captureOnce(true).catch(() => {});
        }, 700);
      };
      img.src = mjpgStreamUrl(activeMonitor);
    }

    function selectMonitor(id) {
      activeMonitor = id;
      renderMonitorPills(knownMonitors);
      if (liveStreamOn) {
        startMjpgOnImg(document.getElementById('screenImg'));
      } else {
        captureOnce();
      }
    }

    function freezeImgFrame(img) {
      try {
        if (img.naturalWidth > 0 && img.naturalHeight > 0) {
          const c = document.createElement('canvas');
          c.width = img.naturalWidth;
          c.height = img.naturalHeight;
          c.getContext('2d').drawImage(img, 0, 0);
          return c.toDataURL('image/jpeg', 0.8);
        }
      } catch (e) {}
      return '';
    }

    function toggleLiveStream(forceState) {
      liveStreamOn = (forceState !== undefined) ? forceState : !liveStreamOn;
      const btn = document.getElementById('liveToggleBtn');
      const img = document.getElementById('screenImg');
      const tapBtn = document.getElementById('screenTapBtn');
      btn.textContent = liveStreamOn ? 'Стоп' : 'Live';
      if (liveStreamOn) {
        if (!knownMonitors.length) {
          rpc({ action: 'screen.capture', monitor: activeMonitor, max_width: 480, quality: 45 }, false)
            .then(r => { knownMonitors = r.monitors || []; renderMonitorPills(knownMonitors); })
            .catch(() => {});
        }
        startMjpgOnImg(img);
        tapBtn.classList.remove('hidden');
        document.getElementById('screenPlaceholder').classList.add('hidden');
      } else {
        stopLiveFallback();
        img.onerror = null;
        const frozen = freezeImgFrame(img);
        if (frozen) {
          img.src = frozen;
        } else {
          img.removeAttribute('src');
          tapBtn.classList.add('hidden');
          document.getElementById('screenPlaceholder').classList.remove('hidden');
        }
      }
    }

    function onScreenTap(ev) {
      const img = document.getElementById('screenImg');
      const rect = img.getBoundingClientRect();
      if (!rect.width || !rect.height) return;
      const nx = Math.max(0, Math.min(1, (ev.clientX - rect.left) / rect.width));
      const ny = Math.max(0, Math.min(1, (ev.clientY - rect.top) / rect.height));
      rpc({ action: 'screen.tap', nx, ny, monitor: activeMonitor, button: tapButtonMode }).then(() => {
        if (!liveStreamOn) setTimeout(() => captureOnce(), 250);
      });
    }

    async function sendLiveText() {
      const inp = document.getElementById('liveTypeInput');
      const text = inp.value;
      if (!text) return;
      await rpc({ action: 'keyboard.type', text });
      inp.value = '';
    }

    async function loadCustomDeck() {
      const wrap = document.getElementById('customDeckWrap');
      try {
        const res = await rpc({ action: 'deck.custom_list' }, false);
        const list = res.buttons || [];
        if (!list.length) { wrap.innerHTML = ''; return; }
        wrap.innerHTML = '<div class="muted" style="margin:6px 0;">Мои кнопки:</div><div class="grid2">' +
          list.map(b => `<div class="row" style="gap:4px;"><button class="btn" style="flex:1;min-width:0;" onclick="rpc({action:'deck.custom_run', id:'${b.id}'})">${escapeHtml(b.label)}</button><button class="btn btn-danger" style="padding:6px;min-height:44px;min-width:38px;" aria-label="Удалить ${escapeHtml(b.label)}" onclick="deleteCustomDeckBtn('${b.id}')">✕</button></div>`).join('') +
          '</div>';
      } catch (e) {
        wrap.innerHTML = '<div class="muted" style="color:var(--danger);margin-top:6px;">Не удалось загрузить кнопки. <button class="btn" style="padding:4px 10px;min-height:32px;font-size:12px;" onclick="loadCustomDeck()">Повторить</button></div>';
      }
    }

    function escapeHtml(s) {
      return String(s).replace(/[&<>"']/g, m => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[m]));
    }

    async function deleteCustomDeckBtn(id) {
      if (!confirm('Удалить эту кнопку?')) return;
      await rpc({ action: 'deck.custom_delete', id });
      loadCustomDeck();
    }

    function openCustomButtonModal() {
      showModalHtml(`<div class="card-title">Новая кнопка Studio Pro</div>
        <div class="muted" style="margin-bottom:8px;">Название:</div>
        <input type="text" id="newCbLabel" aria-label="Название кнопки" placeholder="Напр. YouTube или Alt+Tab">
        <div style="height:8px;"></div>
        <select id="newCbKind" aria-label="Тип действия" style="width:100%;border-radius:14px;border:1px solid var(--border);background:var(--s2);color:var(--txt);padding:11px 14px;font:inherit;">
          <option value="hotkey">Горячая клавиша</option>
          <option value="url">Открыть сайт (URL)</option>
        </select>
        <div style="height:8px;"></div>
        <input type="text" id="newCbTarget" aria-label="Цель (хоткей или URL)" placeholder="alt_tab или https://youtube.com">
        <div class="grid2" style="margin-top:12px;">
          <button class="btn btn-primary" onclick="saveNewCustomBtn()">Сохранить</button>
          <button class="btn" onclick="closeModal()">Отмена</button>
        </div>`);
    }

    async function saveNewCustomBtn() {
      const label = (document.getElementById('newCbLabel').value || '').trim();
      const kind = document.getElementById('newCbKind').value;
      const target = (document.getElementById('newCbTarget').value || '').trim();
      if (!label || !target) return;
      await rpc({ action: 'deck.custom_save', button: { label, kind, target } });
      closeModal();
      loadCustomDeck();
    }

    async function loadProcesses() {
      const wrap = document.getElementById('procListWrap');
      try {
        const res = await rpc({ action: 'processes.list' }, false);
        const list = res.processes || [];
        if (!list.length) { wrap.innerHTML = '<div class="muted">Нет данных</div>'; return; }
        wrap.innerHTML = list.map(p => `
          <div class="file-row">
            <div style="min-width:0;flex:1;">
              <div style="font-size:13px;font-weight:600;overflow:hidden;text-overflow:ellipsis;">${p.name}</div>
              <div class="muted">PID ${p.pid} · ${Math.round(p.mem_mb)} МБ</div>
            </div>
            <button class="btn btn-danger" style="padding:5px 10px;min-height:36px;font-size:12px;" aria-label="Завершить ${p.name}" onclick="killProc(${p.pid}, '${p.name.replace(/'/g, "\\'")}')">✕</button>
          </div>`).join('');
      } catch (e) {
        wrap.innerHTML = '<div class="muted" style="color:var(--danger);">Ошибка загрузки процессов. <button class="btn" style="padding:4px 10px;min-height:32px;font-size:12px;" onclick="loadProcesses()">Повторить</button></div>';
      }
    }

    async function killProc(pid, name) {
      if (!confirm('Завершить процесс ' + name + ' (PID ' + pid + ')?')) return;
      await rpc({ action: 'processes.kill', pid });
      loadProcesses();
    }

    async function openAudioMixerModal() {
      showModalHtml('<div class="card-title"><svg class="ico" style="color:var(--accent);"><use href="#ico-headphones"/></svg><span>Аудиовыходы и микшер</span></div><div class="muted">Загрузка...</div>');
      try {
        const st = await rpc({ action: 'audio.list' });
        const devs = (st.devices || []).map(d =>
          `<button class="btn ${d.active ? 'btn-primary' : ''}" style="width:100%;margin-bottom:6px;justify-content:flex-start;" onclick="switchAudioDev('${d.id.replace(/'/g, "\\'")}')"><svg class="ico"><use href="#${d.active ? 'ico-vol-up' : 'ico-vol-down'}"/></svg><span>${d.name}</span></button>`
        ).join('') || '<div class="muted">Устройства не найдены</div>';
        const apps = (st.sessions || []).map(s => `
          <div style="padding:8px 0;border-bottom:1px solid var(--border);">
            <div class="row" style="justify-content:space-between;margin-bottom:4px;">
              <span style="font-size:13px;font-weight:600;">${s.name}</span>
              <button class="btn" style="padding:4px 9px;min-height:34px;font-size:12px;" onclick="toggleAppMute(${s.pid}, ${!s.muted})"><svg class="ico"><use href="#${s.muted ? 'ico-mute' : 'ico-vol-up'}"/></svg><span>${s.volume}%</span></button>
            </div>
            <input type="range" min="0" max="100" value="${s.volume}" aria-label="Громкость ${s.name}" onchange="setAppVol(${s.pid}, this.value)">
          </div>`).join('') || '<div class="muted">Нет активных аудиопотоков</div>';
        showModalHtml(`<div class="card-title">Устройства вывода</div>${devs}<div class="card-title" style="margin-top:12px;">Микшер программ</div>${apps}<div style="height:10px;"></div><button class="btn" style="width:100%;" onclick="closeModal()">Закрыть</button>`);
      } catch (e) { showModalHtml(`<div class="muted" style="color:var(--danger);">${e.message}</div><button class="btn" style="width:100%;margin-top:10px;" onclick="closeModal()">Закрыть</button>`); }
    }
    async function switchAudioDev(device_id) { await rpc({ action: 'audio.set_output', device_id }); openAudioMixerModal(); }
    async function setAppVol(pid, vol) { await rpc({ action: 'audio.set_app_volume', pid, volume: Number(vol) }); }
    async function toggleAppMute(pid, muted) { await rpc({ action: 'audio.set_app_volume', pid, muted }); openAudioMixerModal(); }

    let dragLocked = false;
    function toggleDragLock() {
      dragLocked = !dragLocked;
      const btn = document.getElementById('dragLockBtn');
      if (btn) btn.classList.toggle('active-seg', dragLocked);
      rpc({ action: 'touchpad', mode: dragLocked ? 'drag_start' : 'drag_end' }, false).catch(() => {});
      setBanner(dragLocked ? 'Drag-Lock включён' : 'Drag-Lock выключен', dragLocked ? 'var(--accent2)' : 'var(--muted)');
    }

    (function setupTouchpad() {
      const area = document.getElementById('touchpadArea');
      let lx = 0, ly = 0, moved = false, pendingX = 0, pendingY = 0, scheduled = false;
      let lastPinchDist = 0, lastTwoY = 0, threeStartX = 0, threeStartY = 0, threeTriggered = false;
      function flushMove() {
        scheduled = false;
        const dx = Math.round(pendingX), dy = Math.round(pendingY);
        pendingX = 0; pendingY = 0;
        if (dx || dy) fetch('/api/v2', { method:'POST', headers:{'Content-Type':'application/json'}, body: JSON.stringify({action:'touchpad', mode:'move', dx, dy}) });
      }
      area.addEventListener('touchstart', (e) => {
        if (e.touches.length === 1) {
          const t = e.touches[0]; lx = t.clientX; ly = t.clientY; moved = false;
        } else if (e.touches.length === 2) {
          const [a, b] = [e.touches[0], e.touches[1]];
          lastPinchDist = Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY);
          lastTwoY = (a.clientY + b.clientY) / 2;
          moved = true;
        } else if (e.touches.length === 3) {
          threeStartX = (e.touches[0].clientX + e.touches[1].clientX + e.touches[2].clientX) / 3;
          threeStartY = (e.touches[0].clientY + e.touches[1].clientY + e.touches[2].clientY) / 3;
          threeTriggered = false;
          moved = true;
        }
      }, { passive: false });
      area.addEventListener('touchmove', (e) => {
        e.preventDefault();
        if (e.touches.length === 1) {
          const t = e.touches[0];
          const dx = (t.clientX - lx) * 1.4, dy = (t.clientY - ly) * 1.4;
          lx = t.clientX; ly = t.clientY;
          if (Math.abs(dx) > 1 || Math.abs(dy) > 1) moved = true;
          pendingX += dx; pendingY += dy;
          if (!scheduled) { scheduled = true; setTimeout(flushMove, 45); }
        } else if (e.touches.length === 2) {
          const [a, b] = [e.touches[0], e.touches[1]];
          const dist = Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY);
          const cy = (a.clientY + b.clientY) / 2;
          const dPinch = dist - lastPinchDist;
          const dScroll = cy - lastTwoY;
          if (Math.abs(dPinch) > 18) {
            lastPinchDist = dist;
            rpc({ action: 'touchpad', mode: 'zoom', delta: dPinch > 0 ? 120 : -120 }, false).catch(() => {});
          } else if (Math.abs(dScroll) > 16) {
            lastTwoY = cy;
            rpc({ action: 'touchpad', mode: 'scroll', delta: dScroll > 0 ? -120 : 120 }, false).catch(() => {});
          }
        } else if (e.touches.length === 3 && !threeTriggered) {
          const cx = (e.touches[0].clientX + e.touches[1].clientX + e.touches[2].clientX) / 3;
          const cy = (e.touches[0].clientY + e.touches[1].clientY + e.touches[2].clientY) / 3;
          const dx = cx - threeStartX, dy = cy - threeStartY;
          if (Math.hypot(dx, dy) > 48) {
            threeTriggered = true;
            const g = Math.abs(dx) > Math.abs(dy) ? (dx > 0 ? 'three_right' : 'three_left') : (dy > 0 ? 'three_down' : 'three_up');
            rpc({ action: 'touchpad', mode: 'gesture', gesture: g }, false).catch(() => {});
          }
        }
      }, { passive: false });
      area.addEventListener('touchend', () => { if (!moved && !dragLocked) tpClick('left'); });
    })();

    let filesLoadId = 0;
    async function loadFiles() {
      const requestId = ++filesLoadId;
      const box = document.getElementById('filesList');
      const status = document.getElementById('filesStatus');
      const refresh = document.getElementById('refreshFilesBtn');
      const copy = {
        ru: ['Загрузка файлов…', 'В папке пока пусто', 'Не удалось загрузить список. Попробуйте ещё раз.', 'Скачать', 'Не удалось скачать файл'],
        uk: ['Завантаження файлів…', 'У папці поки порожньо', 'Не вдалося завантажити список. Спробуйте ще раз.', 'Завантажити', 'Не вдалося завантажити файл'],
        en: ['Loading files…', 'No shared files yet', 'Could not load files. Try again.', 'Download', 'Could not download file']
      };
      const [loading, empty, failed, download, downloadFailed] = copy[lang] || copy.ru;
      refresh.disabled = true;
      box.replaceChildren();
      status.textContent = loading;
      try {
        const res = await rpc({ action: 'files.list' }, false);
        if (requestId !== filesLoadId) return;
        status.textContent = res.files.length ? '' : empty;
        for (const file of res.files) {
          const row = document.createElement('div');
          row.className = 'file-row';
          const info = document.createElement('div');
          const name = document.createElement('strong');
          name.textContent = file.name;
          const size = document.createElement('div');
          size.className = 'muted';
          size.textContent = formatBytes(file.size);
          info.append(name, size);
          const btn = document.createElement('button');
          btn.className = 'btn';
          btn.style.minHeight = '36px';
          btn.style.padding = '6px 10px';
          btn.innerHTML = '<svg class="ico"><use href="#ico-download"/></svg>';
          btn.setAttribute('aria-label', download + ': ' + file.name);
          btn.addEventListener('click', () => downloadFile(file.name).catch(() => {
            setBanner(downloadFailed + ': ' + file.name, 'var(--danger)');
          }));
          row.append(info, btn);
          box.append(row);
        }
      } catch (e) {
        if (requestId === filesLoadId) status.textContent = failed;
      } finally {
        if (requestId === filesLoadId) refresh.disabled = false;
      }
    }

    let activeTransferCanceller = null;

    function formatBytes(bytes) {
      if (bytes >= 1073741824) return (bytes / 1073741824).toFixed(2) + ' GiB';
      if (bytes >= 1048576) return (bytes / 1048576).toFixed(1) + ' MiB';
      if (bytes >= 1024) return (bytes / 1024).toFixed(1) + ' KiB';
      return bytes + ' B';
    }

    function showTransferProgress(title, loaded, total) {
      const wrap = document.getElementById('xferWrap');
      wrap.classList.remove('hidden');
      document.getElementById('xferTitle').textContent = title;
      const pct = total > 0 ? Math.min(100, Math.round((loaded / total) * 100)) : 0;
      document.getElementById('xferBarFill').style.width = (total > 0 ? pct : 35) + '%';
      document.getElementById('xferDetail').textContent = total > 0
        ? `${pct}% · ${formatBytes(loaded)} / ${formatBytes(total)}`
        : formatBytes(loaded);
    }

    function hideTransferProgress() {
      document.getElementById('xferWrap').classList.add('hidden');
      document.getElementById('xferBarFill').style.width = '0%';
      activeTransferCanceller = null;
    }

    function cancelActiveTransfer() {
      if (activeTransferCanceller) {
        const fn = activeTransferCanceller;
        activeTransferCanceller = null;
        fn();
        hideTransferProgress();
        setBanner('Передача отменена', 'var(--warn)');
      }
    }

    async function uploadSelectedFile() {
      const inp = document.getElementById('fileInput');
      const f = inp.files[0];
      if (!f) return;
      const maxStream = (lastStatus && lastStatus.max_stream_file_bytes) ? lastStatus.max_stream_file_bytes : (2 * 1024 * 1024 * 1024);
      if (f.size > maxStream) {
        setBanner('Файл превышает лимит ' + formatBytes(maxStream), 'var(--danger)');
        inp.value = '';
        return;
      }
      showTransferProgress('↑ ' + f.name, 0, f.size);
      try {
        const result = await new Promise((resolve, reject) => {
          const xhr = new XMLHttpRequest();
          activeTransferCanceller = () => xhr.abort();
          xhr.open('POST', '/api/files/upload?name=' + encodeURIComponent(f.name), true);
          xhr.setRequestHeader('Content-Type', 'application/octet-stream');
          xhr.setRequestHeader('X-File-Name', encodeURIComponent(f.name));
          xhr.upload.onprogress = (ev) => {
            if (ev.lengthComputable) showTransferProgress('↑ ' + f.name, ev.loaded, ev.total);
          };
          xhr.onload = () => resolve(xhr);
          xhr.onerror = () => reject(new Error('Ошибка сети при загрузке'));
          xhr.onabort = () => reject(new Error('ABORTED'));
          xhr.send(f);
        });
        if (result.status === 401) {
          isAuthed = false;
          showLoginView();
          return;
        }
        if (result.status === 404) {
          if (f.size > 8 * 1024 * 1024) throw new Error('Relay v1 поддерживает файлы до 8 МБ');
          const buf = await f.arrayBuffer();
          let bin = '';
          const bytes = new Uint8Array(buf);
          for (let i = 0; i < bytes.length; i += 0x8000) bin += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
          await rpc({ action: 'files.put', name: f.name, data: btoa(bin) });
        } else if (result.status < 200 || result.status >= 300) {
          let msg = 'HTTP ' + result.status;
          try { msg = JSON.parse(result.responseText).message || msg; } catch (e) {}
          throw new Error(msg);
        } else {
          setBanner('Файл загружен на ПК', 'var(--ok)');
        }
        loadFiles();
      } catch (e) {
        if (e && e.message !== 'ABORTED') {
          setBanner(e.message || 'Ошибка загрузки', 'var(--danger)');
        }
      } finally {
        hideTransferProgress();
        inp.value = '';
      }
    }

    async function downloadFile(name) {
      const ctrl = new AbortController();
      activeTransferCanceller = () => ctrl.abort();
      showTransferProgress('↓ ' + name, 0, 0);
      try {
        const res = await fetch('/api/files/download?name=' + encodeURIComponent(name), { signal: ctrl.signal });
        if (res.status === 401) {
          isAuthed = false;
          showLoginView();
          return;
        }
        if (res.status === 404 && !res.headers.get('X-PCPR-Stream')) {
          const legacy = await rpc({ action: 'files.get', name });
          const bin = atob(legacy.data);
          const arr = new Uint8Array(bin.length);
          for (let i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
          const url = URL.createObjectURL(new Blob([arr]));
          const a = document.createElement('a'); a.href = url; a.download = name; a.click();
          URL.revokeObjectURL(url);
          return;
        }
        if (!res.ok) {
          let msg = 'HTTP ' + res.status;
          try { msg = (await res.json()).message || msg; } catch (e) {}
          throw new Error(msg);
        }
        const total = parseInt(res.headers.get('Content-Length') || '0', 10) || 0;
        const chunks = [];
        let loaded = 0;
        if (res.body && res.body.getReader) {
          const reader = res.body.getReader();
          while (true) {
            const { done, value } = await reader.read();
            if (done) break;
            chunks.push(value);
            loaded += value.byteLength;
            showTransferProgress('↓ ' + name, loaded, total);
          }
        } else {
          chunks.push(await res.blob());
        }
        const url = URL.createObjectURL(new Blob(chunks));
        const a = document.createElement('a'); a.href = url; a.download = name; a.click();
        setTimeout(() => URL.revokeObjectURL(url), 10000);
        setBanner('Готово', 'var(--ok)');
      } catch (e) {
        if (e && e.name === 'AbortError') return;
        throw e;
      } finally {
        hideTransferProgress();
      }
    }

    async function saveNote() { await rpc({ action: 'note.set', text: document.getElementById('noteBox').value }); }
    async function loadNote() { const res = await rpc({ action: 'note.get' }); document.getElementById('noteBox').value = res.text || ''; }
    async function pushPcClipboard() { await rpc({ action: 'clipboard.set', text: document.getElementById('noteBox').value }); }
    async function pullPcClipboard() { const res = await rpc({ action: 'clipboard.get' }); document.getElementById('noteBox').value = res.text || ''; }

    function showModalHtml(html) {
      const m = document.getElementById('modalRoot');
      m.innerHTML = html;
      if (!m.open) m.showModal();
    }
    document.getElementById('modalRoot').addEventListener('click', (e) => {
      if (e.target === e.currentTarget) closeModal();
    });
    function closeModal() {
      const m = document.getElementById('modalRoot');
      if (m.open) m.close();
    }
    function openTimerModal() {
      showModalHtml(`<div class="card-title">Таймер выключения</div>
        <div class="grid2" style="margin:12px 0;">
          <button class="btn" onclick="rpc({action:'timer.set',minutes:15});closeModal()">15 мин</button>
          <button class="btn" onclick="rpc({action:'timer.set',minutes:30});closeModal()">30 мин</button>
          <button class="btn" onclick="rpc({action:'timer.set',minutes:60});closeModal()">60 мин</button>
          <button class="btn btn-danger" onclick="rpc({action:'timer.cancel'});closeModal()">Отменить</button>
        </div><button class="btn" style="width:100%;" onclick="closeModal()">Закрыть</button>`);
    }
    function openPowerModal() {
      showModalHtml(`<div class="card-title">Управление питанием</div>
        <p class="muted">Подтвердите действие с компьютером:</p>
        <div class="grid2" style="margin:12px 0;">
          <button class="btn btn-warn" onclick="if(confirm('Перезагрузить ПК?')){sendCmd('restart');closeModal();}"><svg class="ico"><use href="#ico-refresh"/></svg><span>Перезагрузка</span></button>
          <button class="btn btn-danger" onclick="if(confirm('Выключить ПК?')){sendCmd('shutdown');closeModal();}"><svg class="ico"><use href="#ico-power"/></svg><span>Выключить</span></button>
        </div><button class="btn" style="width:100%;" onclick="closeModal()">Отмена</button>`);
    }
    function openUnlockModal() {
      if (hostOs === 'linux') { rpc({ action: 'unlock.linux' }).then(() => refreshAll()); return; }
      showModalHtml(`<div class="card-title">Вход в Windows с iPhone</div>
        <p class="muted">Для разблокировки Windows по Face ID установите <code>PCPhoneRemote.ipa</code> из GitHub Releases через Sideloadly / AltStore.</p>
        <div style="height:10px;"></div>
        <button class="btn" style="width:100%;" onclick="closeModal()">Понятно</button>`);
    }

    let nightLightOn = false;
    function setMonitorProfile(profile) { rpc({ action: 'display.set_profile', profile }); }
    function toggleNightLight() {
      nightLightOn = !nightLightOn;
      const b = document.getElementById('nightLightBtn');
      if (b) b.style.borderColor = nightLightOn ? 'var(--warn)' : '';
      rpc({ action: 'display.night_light', enabled: nightLightOn, warmth: 65 });
    }

    async function arriveHomeFlow() {
      setBanner('Отправка Wake-on-LAN...', 'var(--warn)');
      try { await rpc({ action: 'wol.wake', mac: lastStatus?.mac || '' }, false); } catch (e) {}
      for (let i = 0; i < 12; i++) {
        await new Promise(r => setTimeout(r, 2000));
        try {
          const hr = await fetch('/health', { cache: 'no-store' });
          if (hr.ok) {
            setBanner('ПК проснулся — открываю вход', 'var(--ok)');
            await refreshAll();
            openUnlockModal();
            return;
          }
        } catch (e) {}
      }
      setBanner('ПК не ответил за 24 сек', 'var(--warn)');
    }

    let pcAudioAbort = null;
    let pcAudioCtx = null;
    let pcAudioNextTime = 0;
    async function togglePcAudioStream() {
      const btn = document.getElementById('pcAudioBtn');
      if (pcAudioAbort) {
        pcAudioAbort.abort();
        pcAudioAbort = null;
        if (pcAudioCtx) { try { pcAudioCtx.close(); } catch (e) {} pcAudioCtx = null; }
        if (btn) btn.classList.remove('active-seg');
        setBanner('Трансляция звука остановлена');
        return;
      }
      try {
        const ctrl = new AbortController();
        pcAudioAbort = ctrl;
        if (btn) btn.classList.add('active-seg');
        const AC = window.AudioContext || window.webkitAudioContext;
        pcAudioCtx = new AC({ sampleRate: 24000 });
        pcAudioNextTime = pcAudioCtx.currentTime + 0.08;
        const res = await fetch('/api/audio/stream?rate=24000&channels=1', { signal: ctrl.signal });
        if (!res.ok || !res.body) throw new Error('HTTP ' + res.status);
        const reader = res.body.getReader();
        let skipped = 0;
        let carry = new Uint8Array(0);
        while (true) {
          const { done, value } = await reader.read();
          if (done) break;
          let chunk = value;
          if (skipped < 44) {
            const need = 44 - skipped;
            if (chunk.length <= need) { skipped += chunk.length; continue; }
            chunk = chunk.subarray(need);
            skipped = 44;
          }
          const merged = new Uint8Array(carry.length + chunk.length);
          merged.set(carry, 0); merged.set(chunk, carry.length);
          const evenLen = merged.length - (merged.length % 2);
          carry = merged.subarray(evenLen);
          if (evenLen >= 2 && pcAudioCtx) {
            const samples = new Int16Array(merged.buffer, merged.byteOffset, evenLen / 2);
            const buf = pcAudioCtx.createBuffer(1, samples.length, 24000);
            const chData = buf.getChannelData(0);
            for (let i = 0; i < samples.length; i++) chData[i] = samples[i] / 32768.0;
            const src = pcAudioCtx.createBufferSource();
            src.buffer = buf;
            src.connect(pcAudioCtx.destination);
            const startAt = Math.max(pcAudioCtx.currentTime + 0.02, pcAudioNextTime);
            src.start(startAt);
            pcAudioNextTime = startAt + buf.duration;
          }
        }
      } catch (e) {
        if (e && e.name !== 'AbortError') setBanner('Звук недоступен: ' + e.message, 'var(--danger)');
      } finally {
        pcAudioAbort = null;
        if (btn) btn.classList.remove('active-seg');
      }
    }

    let micStreamObj = null;
    let micCtx = null;
    let micProcessor = null;
    async function togglePhoneMicStream() {
      const btn = document.getElementById('phoneMicBtn');
      if (micStreamObj) {
        if (micProcessor) { try { micProcessor.disconnect(); } catch (e) {} micProcessor = null; }
        micStreamObj.getTracks().forEach(tr => tr.stop());
        micStreamObj = null;
        if (micCtx) { try { micCtx.close(); } catch (e) {} micCtx = null; }
        if (btn) btn.classList.remove('active-seg');
        rpc({ action: 'audio.mic_stop' }, false).catch(() => {});
        setBanner('Микрофон остановлен');
        return;
      }
      if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
        setBanner('Для микрофона нужен HTTPS (PWA)', 'var(--warn)');
        return;
      }
      try {
        micStreamObj = await navigator.mediaDevices.getUserMedia({ audio: true });
        const AC = window.AudioContext || window.webkitAudioContext;
        micCtx = new AC({ sampleRate: 16000 });
        const src = micCtx.createMediaStreamSource(micStreamObj);
        micProcessor = micCtx.createScriptProcessor(2048, 1, 1);
        micProcessor.onaudioprocess = (ev) => {
          const input = ev.inputBuffer.getChannelData(0);
          const i16 = new Int16Array(input.length);
          for (let i = 0; i < input.length; i++) {
            const s = Math.max(-1, Math.min(1, input[i]));
            i16[i] = s < 0 ? s * 32768 : s * 32767;
          }
          const bytes = new Uint8Array(i16.buffer);
          let bin = '';
          for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
          fetch('/api/v2', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ action: 'audio.mic_chunk', rate: 16000, channels: 1, pcm_b64: btoa(bin) }) }).catch(() => {});
        };
        src.connect(micProcessor);
        micProcessor.connect(micCtx.destination);
        if (btn) btn.classList.add('active-seg');
        setBanner('Микрофон транслируется на ПК', 'var(--ok)');
      } catch (e) {
        setBanner('Ошибка микрофона: ' + e.message, 'var(--danger)');
      }
    }

    let presTimerId = null;
    let presSeconds = 0;
    function openPresenterModal() {
      const notes = localStorage.getItem('pcpr_presenter_notes') || '';
      showModalHtml(`<div class="card-title">Режим презентера</div>
        <div class="row" style="justify-content:space-between;margin-bottom:8px;">
          <strong id="presTimerLbl" style="font-family:monospace;font-size:20px;">${String(Math.floor(presSeconds/60)).padStart(2,'0')}:${String(presSeconds%60).padStart(2,'0')}</strong>
          <div class="row" style="gap:6px;">
            <button class="btn" onclick="togglePresTimer()">Старт/Пауза</button>
            <button class="btn" onclick="resetPresTimer()">Сброс</button>
          </div>
        </div>
        <div class="grid2" style="margin-bottom:8px;">
          <button class="btn btn-primary" onclick="rpc({action:'touchpad',mode:'key',key:'left'})">← Назад</button>
          <button class="btn btn-primary" onclick="rpc({action:'touchpad',mode:'key',key:'right'})">Далее →</button>
          <button class="btn" onclick="rpc({action:'touchpad',mode:'key',key:'f5'})">Слайдшоу F5</button>
          <button class="btn" onclick="rpc({action:'touchpad',mode:'key',key:'blackout'})">Чёрный экран</button>
        </div>
        <div id="laserPad" class="touchpad" style="height:120px;margin-bottom:8px;">Удерживайте и ведите для лазерной указки</div>
        <textarea id="presNotesBox" aria-label="Заметки докладчика" rows="3" placeholder="Заметки докладчика..." oninput="localStorage.setItem('pcpr_presenter_notes', this.value)">${escapeHtml(notes)}</textarea>
        <button class="btn" style="width:100%;margin-top:8px;" onclick="rpc({action:'presenter.laser',active:false},false).catch(()=>{});closeModal()">Закрыть</button>`);
      const pad = document.getElementById('laserPad');
      let lastSend = 0;
      const sendLaser = (ev, active) => {
        const now = Date.now();
        if (active && now - lastSend < 45) return;
        lastSend = now;
        const r = pad.getBoundingClientRect();
        const t = ev.touches ? ev.touches[0] : ev;
        const nx = t ? Math.max(0, Math.min(1, (t.clientX - r.left) / Math.max(1, r.width))) : 0.5;
        const ny = t ? Math.max(0, Math.min(1, (t.clientY - r.top) / Math.max(1, r.height))) : 0.5;
        fetch('/api/v2', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ action: 'presenter.laser', active, nx, ny, monitor: activeMonitor }) }).catch(() => {});
      };
      pad.addEventListener('touchstart', (e) => { e.preventDefault(); sendLaser(e, true); }, { passive: false });
      pad.addEventListener('touchmove', (e) => { e.preventDefault(); sendLaser(e, true); }, { passive: false });
      pad.addEventListener('touchend', () => sendLaser({}, false));
    }
    function togglePresTimer() {
      if (presTimerId) { clearInterval(presTimerId); presTimerId = null; return; }
      presTimerId = setInterval(() => {
        presSeconds++;
        const el = document.getElementById('presTimerLbl');
        if (el) el.textContent = `${String(Math.floor(presSeconds/60)).padStart(2,'0')}:${String(presSeconds%60).padStart(2,'0')}`;
      }, 1000);
    }
    function resetPresTimer() {
      presSeconds = 0;
      const el = document.getElementById('presTimerLbl');
      if (el) el.textContent = '00:00';
    }

    async function loadVerifiedScripts() {
      const wrap = document.getElementById('verifiedScriptsWrap');
      if (!wrap) return;
      try {
        const res = await rpc({ action: 'scripts.list' }, false);
        const list = res.scripts || [];
        if (!list.length) { wrap.innerHTML = '<div class="muted">Скрипты не настроены (добавьте в /desktop).</div>'; return; }
        wrap.innerHTML = list.map(s => `<div class="file-row"><div><strong>${escapeHtml(s.name)}</strong><div class="muted">${escapeHtml(s.description || '')}</div></div><button class="btn btn-primary" style="min-height:38px;padding:6px 12px;" onclick="runScriptFromPwa('${s.id}','${escapeHtml(s.name).replace(/'/g, "\\'")}')">Пуск</button></div>`).join('');
      } catch (e) { wrap.innerHTML = '<div class="muted">Ошибка загрузки скриптов</div>'; }
    }
    async function runScriptFromPwa(id, name) {
      if (!confirm('Запустить проверенный скрипт «' + name + '» на ПК?')) return;
      const res = await rpc({ action: 'scripts.run', id, confirmed: true });
      alert((res.ok ? 'Готово' : 'Ошибка rc=' + res.exit_code) + '\n\n' + (res.stdout || res.stderr || ''));
    }

    async function loadPwaAudit() {
      const wrap = document.getElementById('pwaAuditWrap');
      if (!wrap) return;
      try {
        const res = await rpc({ action: 'audit.list', limit: 25 }, false);
        const list = res.events || [];
        if (!list.length) { wrap.innerHTML = '<div class="muted">Журнал пока пуст.</div>'; return; }
        wrap.innerHTML = list.map(ev => `<div class="file-row"><div><strong style="color:${ev.ok ? 'var(--ok)' : 'var(--danger)'}">${escapeHtml(ev.action)}</strong><div class="muted">${escapeHtml([ev.actor, ev.ip, ev.detail].filter(Boolean).join(' · '))}</div></div><span class="muted">${ev.ts ? new Date(ev.ts*1000).toLocaleTimeString() : ''}</span></div>`).join('');
      } catch (e) { wrap.innerHTML = '<div class="muted">Ошибка загрузки журнала</div>'; }
    }
    async function clearPwaAudit() {
      if (!confirm('Очистить журнал аудита на ПК?')) return;
      await rpc({ action: 'audit.clear' });
      loadPwaAudit();
    }

    async function refreshTabletPreview() {
      try {
        const res = await rpc({ action: 'screen.capture', monitor: activeMonitor, max_width: 800, quality: 55 }, false);
        const img = document.getElementById('tabletScreenImg');
        img.src = 'data:image/jpeg;base64,' + res.image_b64;
        img.classList.remove('hidden');
        document.getElementById('tabletScreenHint').classList.add('hidden');
      } catch (e) {}
    }

    function showLoginView() {
      document.getElementById('loginView').classList.remove('hidden');
      document.getElementById('appShell').classList.add('hidden');
      document.getElementById('bottomNav').classList.add('hidden');
    }
    function initAuthedView() {
      document.getElementById('loginView').classList.add('hidden');
      document.getElementById('appShell').classList.remove('hidden');
      document.getElementById('bottomNav').classList.remove('hidden');
      applyTranslations();
      refreshAll();
    }

    if (isAuthed) {
      if (location.search) history.replaceState({}, '', location.pathname);
      initAuthedView();
    } else {
      const qsPin = new URLSearchParams(location.search).get('pin') || '';
      if (location.search) history.replaceState({}, '', location.pathname);
      showLoginView();
      if (qsPin) doLogin(qsPin);
    }
