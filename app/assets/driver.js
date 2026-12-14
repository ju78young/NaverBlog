/*
 * 네이버 블로그 스마트에디터 제어 스크립트 (앱이 페이지마다 주입)
 * - PC 글쓰기 화면의 #mainFrame(같은 출처) 안까지 들어가서 찾는다.
 * - 실제 클릭은 앱이 좌표 탭(MotionEvent)으로 누른다(파일 선택창은 사용자 제스처가 필요해서).
 * - 모든 함수는 결과를 JSON 으로 돌려주고, 자세한 로그는 NBPAndroid.log 로 보낸다.
 */
(function () {
  var VERSION = 6;
  if (window.NBP && window.NBP.__v === VERSION) return VERSION;

  function log(m) {
    try { if (window.NBPAndroid && NBPAndroid.log) NBPAndroid.log(String(m)); } catch (e) { }
  }

  function docs() {
    var list = [];
    function add(name, d) {
      for (var i = 0; i < list.length; i++) if (list[i].d === d) return;
      list.push({ name: name, d: d });
    }
    try {
      var f = document.getElementById('mainFrame');
      if (f) {
        try {
          if (f.contentDocument) add('mainFrame', f.contentDocument);
          else log('mainFrame 접근 불가(다른 출처일 수 있음)');
        } catch (e) { log('mainFrame 접근 예외: ' + e.message); }
      }
    } catch (e) { }
    try {
      var ifr = document.querySelectorAll('iframe');
      for (var i = 0; i < ifr.length; i++) {
        try { if (ifr[i].contentDocument) add('iframe' + (i + 1), ifr[i].contentDocument); } catch (e) { }
      }
    } catch (e) { }
    add('top', document);
    return list;
  }

  var SEL_TITLE = [
    'div.se-component.se-documentTitle .se-text-paragraph',
    '.se-documentTitle [contenteditable="true"]',
    '.se-title-text .se-text-paragraph',
    '.se-title-text',
    'input[placeholder*="제목"]',
    'textarea[placeholder*="제목"]',
    'div[data-a11y-title="제목"] [contenteditable="true"]',
    '[data-placeholder*="제목"][contenteditable="true"]',
    'input.se-input'
  ];
  var SEL_BODY_CONTAINER = ['.se-main-container', '.se-content', '.se-component-list', '.se2_inputarea', 'body'];
  var SEL_EDIT = [
    '.se-text-paragraph', '.se2_inputarea[contenteditable="true"]',
    '.se-editable[contenteditable="true"]', 'div[contenteditable="true"]'
  ];
  var SEL_IMAGE = [
    'button.se-image-toolbar-button',
    '.se-image-toolbar-button',
    'button[data-name="image"]',
    'button[class*="image-toolbar"]',
    'button[class*="image_btn"]',
    '.se-toolbar button[class*="image"]'
  ];
  var SEL_SAVE = [
    'button[class*="save_btn"]', 'a[class*="save_btn"]', 'button[class*="se-save"]',
    'button[data-name="save"]', 'button[class*="save"]'
  ];
  var SEL_PUBLISH = ['button[class*="publish_btn"]', 'a[class*="publish_btn"]', 'button[class*="publish"]',
    'button[class*="btn_submit"]', 'button[class*="submit"]'];
  var SEL_CONFIRM = ['button[class*="confirm_btn"]', 'button[class*="confirm"]',
    '.publish_layer button', '[class*="publish_layer"] button',
    '.se-popup-button-confirm'];

  function visible(el) {
    try {
      var r = el.getBoundingClientRect();
      var st = (el.ownerDocument.defaultView || window).getComputedStyle(el);
      return r.width > 3 && r.height > 3 && st.visibility !== 'hidden' && st.display !== 'none' && st.opacity !== '0';
    } catch (e) { return false; }
  }

  function firstMatch(sels, onlyVisible) {
    var ds = docs();
    for (var i = 0; i < ds.length; i++) {
      for (var j = 0; j < sels.length; j++) {
        var els;
        try { els = ds[i].d.querySelectorAll(sels[j]); } catch (e) { continue; }
        for (var k = 0; k < els.length; k++) {
          if (onlyVisible === false || visible(els[k])) {
            return { el: els[k], sel: sels[j], frame: ds[i].name, doc: ds[i].d };
          }
        }
      }
    }
    return null;
  }

  function inEditorDoc() {
    var ds = docs();
    for (var i = 0; i < ds.length; i++) {
      if (ds[i].d.querySelector('.se-component') || ds[i].d.querySelector('.se-main-container')) return ds[i];
    }
    return ds[ds.length - 1];
  }

  function bodyTarget() {
    var ed = inEditorDoc();
    var d = ed.d;
    var best = null;
    for (var j = 0; j < SEL_EDIT.length && !best; j++) {
      var els;
      try { els = d.querySelectorAll(SEL_EDIT[j]); } catch (e) { continue; }
      for (var k = 0; k < els.length; k++) {
        var el = els[k];
        if (el.closest && el.closest('.se-documentTitle')) continue;
        var editable = el.isContentEditable || el.getAttribute('contenteditable') === 'true';
        if (!editable) continue;
        if (!visible(el)) continue;
        best = el; // 마지막(맨 아래) 문단을 잡는다 = 본문 끝
      }
    }
    if (!best) {
      for (var c = 0; c < SEL_BODY_CONTAINER.length && !best; c++) {
        var cont = d.querySelector(SEL_BODY_CONTAINER[c]);
        if (cont && (cont.isContentEditable || cont.getAttribute('contenteditable') === 'true')) best = cont;
      }
    }
    if (!best) return null;
    return { el: best, frame: ed.name, doc: d };
  }

  function statsOf(d) {
    var out = { paragraphs: 0, components: 0, imageComponents: 0, imgTags: 0, textLength: 0 };
    try {
      out.paragraphs = d.querySelectorAll('.se-text-paragraph').length;
      out.components = d.querySelectorAll('.se-component').length;
      out.imageComponents = d.querySelectorAll('.se-component-image, .se-module-image').length;
      out.imgTags = d.querySelectorAll('img').length;
      var root = d.querySelector('.se-main-container') || d.body;
      if (root) {
        // 안내 문구(placeholder)는 빼고 센다 — 첫 입력 때 사라지며 글자 수가 오히려 줄어든다.
        var len = (root.innerText || '').length;
        var phs = root.querySelectorAll('.se-placeholder');
        for (var p = 0; p < phs.length; p++) len -= (phs[p].innerText || '').length;
        out.textLength = Math.max(0, len);
      }
    } catch (e) { }
    return out;
  }

  function stats() {
    var ed = inEditorDoc();
    var s = statsOf(ed.d);
    s.frame = ed.name;
    s.url = location.href;
    return s;
  }

  /** iframe 안 요소의 좌표를 최상위 문서 기준으로 옮긴다. */
  function frameOffset(d) {
    if (!d || d === document) return { x: 0, y: 0 };
    try {
      var ifr = document.querySelectorAll('iframe');
      for (var i = 0; i < ifr.length; i++) {
        var cd = null;
        try { cd = ifr[i].contentDocument; } catch (e) { continue; }
        if (cd === d) {
          var r = ifr[i].getBoundingClientRect();
          return { x: r.left, y: r.top };
        }
      }
    } catch (e) { }
    return { x: 0, y: 0 };
  }

  function rectInTop(el, d) {
    var r = el.getBoundingClientRect();
    var off = frameOffset(d);
    return {
      x: Math.round(r.left + off.x), y: Math.round(r.top + off.y),
      w: Math.round(r.width), h: Math.round(r.height)
    };
  }

  function tapInfo(m, what) {
    try {
      m.el.scrollIntoView({ block: 'center', inline: 'center' });
    } catch (e) { }
    var r = rectInTop(m.el, m.doc);
    if (r.x < 0 || r.y < 0) {
      try { window.scrollTo(0, 0); m.el.scrollIntoView({ block: 'nearest', inline: 'nearest' }); } catch (e) { }
      r = rectInTop(m.el, m.doc);
    }
    // 상단 고정 헤더(N 로고 등)가 버튼 위를 덮고 있으면 아래로 조금 스크롤해 비킨다.
    try {
      var cx = r.x + r.w / 2, cy = r.y + r.h / 2;
      var hit = document.elementFromPoint(cx, cy);
      if (hit && m.el !== hit && !m.el.contains(hit) && !hit.contains(m.el)) {
        window.scrollBy(0, -100);
        r = rectInTop(m.el, m.doc);
      }
    } catch (e) { }
    var vv = null;
    try { vv = window.visualViewport; } catch (e) { }
    var vw = (vv && vv.width > 0) ? vv.width : (window.innerWidth || 0);
    var vh = (vv && vv.height > 0) ? vv.height : (window.innerHeight || 0);
    var vox = (vv && vv.offsetLeft) ? vv.offsetLeft : 0;
    var voy = (vv && vv.offsetTop) ? vv.offsetTop : 0;
    var rx = r.x - vox;
    var ry = r.y - voy;
    var info = { ok: r.w > 4 && r.h > 4 && rx >= 0 && ry >= 0, what: what, sel: m.sel, frame: m.frame,
                 rect: { x: Math.round(rx), y: Math.round(ry), w: r.w, h: r.h },
                 vw: vw, vh: vh,
                 dpr: (window.devicePixelRatio || 1) };
    if (m.frame === 'top' && location.href.indexOf('nid.naver.com') >= 0) info.login = true;
    if (!info.ok) {
      try { m.el.click(); info.clicked = true; } catch (e) { info.clicked = false; }
    }
    return info;
  }

  function findByText(words, excludeWords) {
    var ds = docs();
    for (var i = 0; i < ds.length; i++) {
      var els;
      try { els = ds[i].d.querySelectorAll('button, a, [role="button"], li, label, span'); } catch (e) { continue; }
      for (var k = 0; k < els.length; k++) {
        var el = els[k];
        var t = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
        if (!t || t.length > 24) continue;
        var matched = false;
        for (var w = 0; w < words.length; w++) if (t === words[w] || t.indexOf(words[w]) >= 0) matched = true;
        if (!matched) continue;
        var cls = (el.className && el.className.baseVal !== undefined) ? el.className.baseVal : (el.className || '');
        cls = String(cls);
        var bad = false;
        if (excludeWords) for (var x = 0; x < excludeWords.length; x++) if (cls.indexOf(excludeWords[x]) >= 0) bad = true;
        if (bad) continue;
        if (!visible(el)) continue;
        return { el: el, sel: 'text:' + words[0], frame: ds[i].name, doc: ds[i].d };
      }
    }
    return null;
  }

  var NBP = {
    __v: VERSION,

    ping: function () { return { ok: true, v: VERSION, url: location.href }; },

    ready: function () {
      // 새 글쓰기 화면을 여는 중이면 곧 사라질 옛 화면에는 쓰지 않는다.
      if (window.__nbpStale) return { ok: false, stale: true, url: location.href };
      var t = bodyTarget();
      var title = firstMatch(SEL_TITLE);
      var imgBtn = firstMatch(SEL_IMAGE);
      var login = location.href.indexOf('nid.naver.com') >= 0;
      var ifrCount = 0;
      try { ifrCount = document.querySelectorAll('iframe').length; } catch (e) { }
      return {
        ok: !!t, url: location.href, frame: t ? t.frame : null, login: login,
        hasTitle: !!title, titleSel: title ? title.sel : null,
        hasToolbar: !!imgBtn, ifrCount: ifrCount,
        editor: !!inEditorDoc().d.querySelector('.se-component')
      };
    },

    stats: stats,

    titleTapInfo: function () {
      var m = firstMatch(SEL_TITLE);
      if (!m) return { ok: false, error: '제목 칸을 찾지 못했습니다' };
      try { m.el.scrollIntoView({ block: 'center' }); } catch (e) { }
      return tapInfo(m, 'titleTap');
    },

    titleIs: function (title) {
      var m = firstMatch(SEL_TITLE);
      if (!m) return { ok: false };
      var norm = function (s) { return String(s || '').replace(/\s+/g, ' ').trim(); };
      var now = m.el.value !== undefined && m.el.value !== null ? m.el.value : (m.el.innerText || m.el.textContent);
      var ph = m.el.querySelector('.se-placeholder');
      return { ok: !(ph && visible(ph)) && norm(now).indexOf(norm(title)) >= 0 };
    },

    setTitle: function (title, skipPaste) {
      var m = firstMatch(SEL_TITLE);
      if (!m) return { ok: false, error: '제목 칸을 찾지 못했습니다', tried: SEL_TITLE };
      var el = m.el, d = m.doc;
      var tag = (el.tagName || '').toLowerCase();
      try { el.focus(); el.click(); } catch (e) { }
      if (tag === 'input' || tag === 'textarea') {
        try {
          var desc = Object.getOwnPropertyDescriptor(el.constructor.prototype, 'value');
          if (desc && desc.set) desc.set.call(el, title); else el.value = title;
        } catch (e) { el.value = title; }
        try {
          el.dispatchEvent(new Event('input', { bubbles: true }));
          el.dispatchEvent(new Event('change', { bubbles: true }));
        } catch (e) { }
        return { ok: el.value === title, mode: 'input', sel: m.sel, frame: m.frame, now: el.value };
      }
      // contenteditable: 가짜 textContent 수정 없이 에디터 모델이 받는 입력 경로만 사용
      var titleText = function () {
        var ph = el.querySelector('.se-placeholder');
        var phTxt = ph ? (ph.innerText || ph.textContent || '').trim() : '';
        var full = (el.innerText || el.textContent || '').trim();
        if (ph && visible(ph) && full === phTxt) return '';
        return full;
      };
      try {
        var sel = (d.defaultView || window).getSelection();
        var r = d.createRange();
        r.selectNodeContents(el);
        sel.removeAllRanges(); sel.addRange(r);
      } catch (e) { log('제목 선택 실패: ' + e.message); }
      var now = '', strategy = 'none';
      // 1) 합성 paste 이벤트
      if (!skipPaste) try {
        var dt = new DataTransfer();
        dt.setData('text/plain', title);
        var ev = new ClipboardEvent('paste', { bubbles: true, cancelable: true });
        try { Object.defineProperty(ev, 'clipboardData', { value: dt }); } catch (e) { }
        (d.activeElement || el).dispatchEvent(ev);
        now = titleText();
        if (now.indexOf(title) >= 0) strategy = 'paste';
        // 에디터가 붙여넣기를 가져갔으면 늦게 반영될 수 있다 — 여기서 또 넣으면 두 번 들어간다.
        else if (ev.defaultPrevented) return { ok: false, pending: true, mode: 'paste', sel: m.sel, frame: m.frame };
      } catch (e) { log('제목 paste 실패: ' + e.message); }
      // 2) execCommand('insertText')
      if (now.indexOf(title) < 0) {
        try {
          d.execCommand('insertText', false, title);
          now = titleText();
          if (now.indexOf(title) >= 0) strategy = 'insertText';
        } catch (e) { log('제목 insertText 실패: ' + e.message); }
      }
      // 3) InputEvent('beforeinput')
      if (now.indexOf(title) < 0) {
        try {
          el.dispatchEvent(new InputEvent('beforeinput', { bubbles: true, cancelable: true, inputType: 'insertText', data: title }));
          now = titleText();
          if (now.indexOf(title) >= 0) strategy = 'beforeinput';
        } catch (e) { }
      }
      var phEl = el.querySelector('.se-placeholder');
      var phVis = !!(phEl && visible(phEl));
      return {
        ok: now.indexOf(title) >= 0 && !phVis,
        mode: strategy, sel: m.sel, frame: m.frame,
        phVisible: phVis, now: now.substring(0, 120)
      };
    },

    pasteSegment: function (html, plain, skipPaste) {
      var t = bodyTarget();
      if (!t) return { ok: false, error: '본문 영역을 찾지 못했습니다' };
      var el = t.el, d = t.doc;
      try { el.focus(); } catch (e) { }
      try {
        var r = d.createRange();
        r.selectNodeContents(el);
        r.collapse(false);
        var s = (d.defaultView || window).getSelection();
        s.removeAllRanges(); s.addRange(r);
      } catch (e) { }
      var before = statsOf(d);
      var strategy = 'none';
      // 1) 붙여넣기 이벤트 (서식·표가 가장 잘 살아남는 경로) — 한 번만 보낸다
      if (!skipPaste) {
        try {
          var dt = new DataTransfer();
          dt.setData('text/html', html);
          dt.setData('text/plain', plain || '');
          var ev = new ClipboardEvent('paste', { bubbles: true, cancelable: true });
          try { Object.defineProperty(ev, 'clipboardData', { value: dt }); } catch (e) { }
          var tgt = d.activeElement || el;
          tgt.dispatchEvent(ev);
          // 포커스가 본문 밖에 있어 아무도 안 받았을 때만 본문에 직접 보낸다.
          if (!ev.defaultPrevented && tgt !== el) el.dispatchEvent(ev);
          // 에디터가 가져갔으면 앱이 반영을 기다린다(바로 대체 입력을 하면 본문이 중복된다).
          if (ev.defaultPrevented) return { ok: true, strategy: 'paste', before: before, after: statsOf(d), frame: t.frame };
        } catch (e) { log('paste 이벤트 실패: ' + e.message); }
      }

      strategy = 'insertHTML';
      try { d.execCommand('insertHTML', false, html); } catch (e) { log('insertHTML 실패: ' + e.message); }
      var after = statsOf(d);
      if (after.textLength <= before.textLength) {
        strategy = 'insertText';
        try { d.execCommand('insertText', false, plain || ''); } catch (e) { log('insertText 실패: ' + e.message); }
        after = statsOf(d);
      }
      return {
        ok: after.textLength > before.textLength || after.paragraphs > before.paragraphs,
        strategy: strategy, before: before, after: after, frame: t.frame
      };
    },

    typePlain: function (plain) {
      var t = bodyTarget();
      if (!t) return { ok: false, error: '본문 영역을 찾지 못했습니다' };
      var el = t.el, d = t.doc;
      try { el.focus(); } catch (e) { }
      var before = statsOf(d);
      var lines = String(plain || '').split('\n');
      for (var i = 0; i < lines.length; i++) {
        try { d.execCommand('insertText', false, lines[i]); } catch (e) { }
        if (i < lines.length - 1) {
          try { d.execCommand('insertParagraph', false, null); } catch (e) {
            try { d.execCommand('insertText', false, '\n'); } catch (e2) { }
          }
        }
      }
      var after = statsOf(d);
      return { ok: after.textLength > before.textLength, before: before, after: after, frame: t.frame };
    },

    /** 사진 버튼 위치만 알려준다. 실제 탭은 앱이 좌표로 누른다(사용자 제스처 필요). */
    imageButton: function () {
      var m = firstMatch(SEL_IMAGE);
      if (!m) return { ok: false, error: '사진 버튼을 찾지 못했습니다', tried: SEL_IMAGE };
      var t = bodyTarget();
      if (t) {
        try {
          var r = t.doc.createRange();
          r.selectNodeContents(t.el); r.collapse(false);
          var s = (t.doc.defaultView || window).getSelection();
          s.removeAllRanges(); s.addRange(r);
          t.el.focus();
        } catch (e) { }
      }
      return tapInfo(m, 'image');
    },

    /** 포커스를 다시 건드리지 않고 현재 화면에서 사진 버튼 좌표만 다시 잰다. */
    imageRectOnly: function () {
      var m = firstMatch(SEL_IMAGE);
      if (!m) return { ok: false, error: '사진 버튼을 찾지 못했습니다', tried: SEL_IMAGE };
      return tapInfo(m, 'image');
    },

    confirmImagePopup: function () {
      var sels = ['.se-popup-image-collage button[class*="confirm"]',
        '.se-popup-alert-confirm button',
        '.se-popup button.se-popup-button-confirm',
        '.se-popup button[class*="popup-button-confirm"]',
        '[role="dialog"] button[class*="confirm"]'];
      var m = firstMatch(sels);
      if (!m) return { ok: false, error: '첨부 확인 팝업 없음' };
      return tapInfo(m, 'confirmImage');
    },

    dismissPopups: function () {
      var clicked = [];
      var sels = ['button.se-popup-button-cancel', '.se-popup-button-cancel',
        '.se-popup-alert button.se-popup-button-cancel',
        '.se-popup button[class*="cancel"]',
        'button.se-help-panel-close-button', 'button[class*="close_button"]'];
      for (var i = 0; i < sels.length; i++) {
        var m = firstMatch([sels[i]]);
        if (m) {
          try { m.el.click(); clicked.push(sels[i]); } catch (e) { }
        }
      }
      // 클래스명이 다를 때를 대비해 팝업/다이얼로그 안의 '취소' 버튼을 직접 찾는다.
      var ds = docs();
      for (var d = 0; d < ds.length; d++) {
        try {
          var pops = ds[d].d.querySelectorAll('.se-popup, .se-popup-alert, [role="dialog"], [class*="popup"]');
          for (var p = 0; p < pops.length; p++) {
            var btns = pops[p].querySelectorAll('button, a');
            for (var b = 0; b < btns.length; b++) {
              var txt = (btns[b].innerText || btns[b].textContent || '').replace(/\s+/g, ' ').trim();
              if (txt === '취소' || txt === '닫기') {
                btns[b].click();
                clicked.push('popup:' + txt);
              }
            }
          }
        } catch (e) { }
      }
      return { ok: true, clicked: clicked };
    },

    saveButton: function () {
      var m = firstMatch(SEL_SAVE);
      if (!m) m = findByText(['임시저장', '저장'], ['publish', '발행']);
      if (!m) return { ok: false, error: '저장 버튼을 찾지 못했습니다', tried: SEL_SAVE };
      return tapInfo(m, 'save');
    },

    publishButton: function () {
      var m = firstMatch(SEL_PUBLISH);
      if (!m) m = findByText(['발행'], ['confirm', 'save', 'reserve']);
      if (!m) return { ok: false, error: '발행 버튼을 찾지 못했습니다', tried: SEL_PUBLISH };
      return tapInfo(m, 'publish');
    },

    /** 발행 패널에서 공개 범위를 고른다. private=true → 비공개. (라디오 토글은 제스처 없이도 눌린다) */
    chooseVisibility: function (priv) {
      var ids = priv ? ['open_private'] : ['open_public'];
      var ds = docs();
      for (var i = 0; i < ds.length; i++) {
        for (var j = 0; j < ids.length; j++) {
          var el = null;
          try { el = ds[i].d.getElementById(ids[j]); } catch (e) { }
          if (!el) continue;
          var target = el;
          try {
            var lb = ds[i].d.querySelector('label[for="' + ids[j] + '"]');
            if (lb) target = lb;
          } catch (e) { }
          try { target.click(); } catch (e) { }
          try { el.checked = true; el.dispatchEvent(new Event('change', { bubbles: true })); } catch (e) { }
          var r = rectInTop(target, ds[i].d);
          var vv = null;
          try { vv = window.visualViewport; } catch (e) { }
          var vw = (vv && vv.width > 0) ? vv.width : (window.innerWidth || 0);
          var vh = (vv && vv.height > 0) ? vv.height : (window.innerHeight || 0);
          var vox = (vv && vv.offsetLeft) ? vv.offsetLeft : 0;
          var voy = (vv && vv.offsetTop) ? vv.offsetTop : 0;
          return { ok: true, sel: '#' + ids[j], frame: ds[i].name,
                   rect: { x: Math.round(r.x - vox), y: Math.round(r.y - voy), w: r.w, h: r.h },
                   vw: vw, vh: vh,
                   dpr: (window.devicePixelRatio || 1) };
        }
      }
      // '공개'만으로 찾으면 '비공개'도 걸린다.
      var words = priv ? ['비공개', '나만보기', '나만 보기'] : ['전체공개', '전체 공개'];
      var m = findByText(words, ['confirm', 'publish']);
      if (!m) return { ok: false, error: '공개 범위 항목을 찾지 못했습니다' };
      try { m.el.click(); } catch (e) { }
      return tapInfo(m, 'visibility');
    },

    confirmPublish: function () {
      hookNet();
      // 1) 네이버 스마트에디터 발행 레이어 안의 최종 확인 버튼(confirm_btn)을 최우선으로 찾는다.
      var m = firstMatch(['button[class*="confirm_btn"]', '[class*="publish_layer"] button[class*="confirm"]']);
      if (!m) {
        var ds = docs();
        for (var i = 0; i < ds.length && !m; i++) {
          var d = ds[i].d;
          var layers = d.querySelectorAll('[class*="publish_layer"], [class*="layer_publish"], [class*="PublishLayer"], .se-publish-layer');
          for (var l = 0; l < layers.length && !m; l++) {
            var btns = layers[l].querySelectorAll('button, a');
            for (var b = 0; b < btns.length; b++) {
              var txt = (btns[b].innerText || btns[b].textContent || '').replace(/\s+/g, ' ').trim();
              if ((txt === '발행' || txt === '등록' || txt === '확인') && visible(btns[b])) {
                m = { el: btns[b], sel: 'layer_btn', frame: ds[i].name, doc: d };
                break;
              }
            }
          }
        }
      }
      if (!m) m = findByText(['발행', '등록'], ['save', 'reserve', '닫기', 'fold', 'cancel']);
      if (!m) return { ok: false, error: '발행 확인 버튼을 찾지 못했습니다' };
      var txt2 = (m.el.innerText || m.el.textContent || '').replace(/\s+/g, ' ').trim();
      var dis2 = !!m.el.disabled || String(m.el.getAttribute('aria-disabled')) === 'true' || /disabled/i.test(m.el.className || '');
      var layerEl = m.doc.querySelector('[class*="publish_layer"], [class*="layer_publish"], [class*="PublishLayer"], .se-publish-layer');
      var layerTxt = layerEl ? String(layerEl.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 180) : '';
      var info2 = tapInfo(m, 'confirmPublish');
      info2.btnText = txt2;
      info2.jsClicked = false;
      info2.disabled = dis2;
      info2.layer = layerTxt;
      return info2;
    },

    /** v1.2.18 — 발행 후 상태: 안쪽 글쓰기 창(mainFrame) 주소 · 발행 창이 열려 있는지 · 오류 안내 문구 */
    publishState: function () {
      var ds = docs();
      var main = '', popups = [], layerOpen = false, frames = [];
      try {
        var f = document.getElementById('mainFrame');
        if (f) {
          try { main = (f.contentWindow && f.contentWindow.location && f.contentWindow.location.href) || ''; } catch (e) { }
          if (!main && f.src) main = f.src;
        }
      } catch (e) { }
      var ERR = /오류|실패|필수|입력해|선택해|확인해|없습니다|초과|제한|다시 시도/;
      for (var i = 0; i < ds.length; i++) {
        var d = ds[i].d;
        try { frames.push(ds[i].name + '=' + String(d.location.href).slice(0, 90)); } catch (e) { }
        var lyr = d.querySelector('[class*="publish_layer"], [class*="layer_publish"], [class*="PublishLayer"], .se-publish-layer');
        if (lyr && visible(lyr)) layerOpen = true;
        var els = d.querySelectorAll('.se-popup, [role="dialog"], [role="alert"], [class*="alert"], [class*="toast"], [class*="error"], [class*="layer_popup"]');
        for (var j = 0; j < els.length; j++) {
          if (!visible(els[j])) continue;
          var t = (els[j].innerText || '').replace(/\s+/g, ' ').trim();
          if (t && ERR.test(t) && popups.length < 3) popups.push(t.slice(0, 120));
        }
      }
      return { main: main, top: location.href, layerOpen: layerOpen, popups: popups, frames: frames };
    },

    afterPublishCheck: function () {
      var ds = docs();
      var popups = [];
      var layerOpen = false;
      for (var i = 0; i < ds.length; i++) {
        var d = ds[i].d;
        var lyr = d.querySelector('[class*="publish_layer"], [class*="layer_publish"], [class*="PublishLayer"], .se-publish-layer');
        if (lyr && visible(lyr)) layerOpen = true;
        var els = d.querySelectorAll('.se-popup, [role="dialog"], [role="alert"], [class*="alert"], [class*="toast"], [class*="error"], [class*="layer_popup"]');
        for (var j = 0; j < els.length; j++) {
          if (!visible(els[j])) continue;
          var t = (els[j].innerText || '').replace(/\s+/g, ' ').trim();
          if (t && popups.length < 4) popups.push(t.slice(0, 120));
        }
      }
      return { url: location.href, layerOpen: layerOpen, popups: popups };
    },

    inspect: function () {
      var out = {
        v: VERSION, url: location.href, title: document.title, login: location.href.indexOf('nid.naver.com') >= 0,
        frames: [], found: {}, stats: stats()
      };
      var ds = docs();
      for (var i = 0; i < ds.length; i++) {
        out.frames.push({
          name: ds[i].name, href: (function () { try { return ds[i].d.location.href; } catch (e) { return '?'; } })(),
          editable: ds[i].d.querySelectorAll('[contenteditable="true"]').length,
          components: ds[i].d.querySelectorAll('.se-component').length,
          paragraphs: ds[i].d.querySelectorAll('.se-text-paragraph').length
        });
      }
      out.found.title = (function () { var m = firstMatch(SEL_TITLE); return m ? m.sel : null; })();
      out.found.body = !!bodyTarget();
      out.found.image = (function () { var m = firstMatch(SEL_IMAGE); return m ? m.sel : null; })();
      out.found.save = (function () { var m = firstMatch(SEL_SAVE) || findByText(['임시저장', '저장'], ['publish']); return m ? m.sel : null; })();
      out.found.publish = (function () { var m = firstMatch(SEL_PUBLISH) || findByText(['발행'], ['confirm']); return m ? m.sel : null; })();
      return out;
    }
  };

  function netLog(msg) {
    try {
      if (window.NBPAndroid) { window.NBPAndroid.log(msg); return; }
      if (window.parent && window.parent.NBPAndroid) { window.parent.NBPAndroid.log(msg); return; }
      if (window.top && window.top.NBPAndroid) { window.top.NBPAndroid.log(msg); }
    } catch (e) { }
  }

  function hookNet() {
    var ds = docs();
    for (var i = 0; i < ds.length; i++) {
      try {
        var w = ds[i].d.defaultView || window;
        if (w.__nbpNetHooked) continue;
        w.__nbpNetHooked = true;
        if (w.fetch) {
          var origFetch = w.fetch;
          w.fetch = function (input, init) {
            var u = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
            return origFetch.apply(this, arguments).then(function (res) {
              if (/write|publish|save|rabbit|post|blog/i.test(u) && !/\.js|\.css|\.png|\.jpg/i.test(u)) {
                try {
                  res.clone().text().then(function (t) {
                    netLog('NET fetch ' + res.status + ' ' + u.slice(0, 80) + ' -> ' + t.slice(0, 200));
                  });
                } catch (e) { }
              }
              return res;
            });
          };
        }
        if (w.XMLHttpRequest) {
          var origOpen = w.XMLHttpRequest.prototype.open;
          w.XMLHttpRequest.prototype.open = function (m, u) {
            this.__nbpUrl = u || '';
            return origOpen.apply(this, arguments);
          };
          var origSend = w.XMLHttpRequest.prototype.send;
          w.XMLHttpRequest.prototype.send = function () {
            var self = this;
            var u = self.__nbpUrl || '';
            if (/write|publish|save|rabbit|post|blog/i.test(u) && !/\.js|\.css/i.test(u)) {
              self.addEventListener('loadend', function () {
                try {
                  netLog('NET xhr ' + self.status + ' ' + u.slice(0, 80) + ' -> ' + String(self.responseText || '').slice(0, 200));
                } catch (e) { }
              });
            }
            return origSend.apply(this, arguments);
          };
        }
      } catch (e) { }
    }
  }

  window.NBP = NBP;
  log('드라이버 주입 완료 v' + VERSION + ' — ' + location.href);
  return VERSION;
})();
