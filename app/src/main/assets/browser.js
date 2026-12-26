// Maya's background browser: run in the page by Browser.java (Runtime.evaluate, in an isolated world the page's own
// scripts can't reach) for the agents' browser tools.
// It reads the whole page as text with numbered items ([12]), and finds an item again by its number. The numbers
// are kept on the elements (data-maya-ref), so they stay valid until the page changes.
(function () {
  if (window.__maya) return;
  var B = window.__maya = {seq: 0};
  // a new world on a page Maya already numbered: go on from its numbers, so none is given twice
  document.querySelectorAll('[data-maya-ref]').forEach(function (el) {
    B.seq = Math.max(B.seq, +el.getAttribute('data-maya-ref') || 0);
  });
  var SKIP = {SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, TEMPLATE: 1, HEAD: 1, META: 1, LINK: 1, SVG: 1, CANVAS: 1};
  var BLOCK = /^(block|flex|grid|list-item|table|table-row|table-caption|flow-root)$/;
  var ROLES = /^(button|link|checkbox|radio|tab|menuitem|menuitemcheckbox|menuitemradio|switch|option|combobox|textbox|searchbox|slider|spinbutton)$/;

  function clean(s, n) {
    s = (s || '').replace(/\s+/g, ' ').trim();
    return n && s.length > n ? s.slice(0, n - 1) + '…' : s;
  }

  function shown(el) {
    var s = getComputedStyle(el);
    if (s.display === 'none' || s.visibility === 'hidden' || s.visibility === 'collapse') return false;
    if (parseFloat(s.opacity) === 0 && !el.matches('input,select,textarea')) return false;
    return true;
  }

  function role(el) {
    var r = (el.getAttribute('role') || '').toLowerCase(), t = el.tagName;
    if (ROLES.test(r)) return r;
    if (t === 'A' && el.hasAttribute('href')) return 'link';
    if (t === 'BUTTON' || t === 'SUMMARY') return 'button';
    if (t === 'SELECT') return 'select';
    if (t === 'TEXTAREA') return 'textbox';
    if (t === 'INPUT') {
      var ty = (el.type || 'text').toLowerCase();
      if (ty === 'hidden') return null;
      if (ty === 'submit' || ty === 'button' || ty === 'reset' || ty === 'image') return 'button';
      if (ty === 'checkbox' || ty === 'radio') return ty;
      if (ty === 'range') return 'slider';
      if (ty === 'file') return 'file';
      return ty === 'search' ? 'searchbox' : 'textbox';
    }
    if (el.isContentEditable && !(el.parentElement && el.parentElement.isContentEditable)) return 'textbox';
    if (el.hasAttribute('onclick') || (el.tabIndex >= 0 && getComputedStyle(el).cursor === 'pointer' && t !== 'BODY')) return 'button';
    if (iconButton(el)) return 'button';
    return null;
  }

  // A small thing that's clicked but can't be focused (a banner's ✕, an icon with a click handler): it shows the
  // hand pointer, its parent doesn't (or it's just a part of a bigger clickable thing), it has few words and nothing
  // usable inside
  function iconButton(el) {
    if (el === document.body || el === document.documentElement || getComputedStyle(el).cursor !== 'pointer') return false;
    var p = el.parentElement || (el.parentNode && el.parentNode.host);
    if (p && getComputedStyle(p).cursor === 'pointer') return false;
    if (clean(el.innerText || el.textContent).length > 30) return false;
    if (el.querySelector('a[href],button,input,select,textarea,[onclick],[tabindex]:not([tabindex="-1"]),'
      + '[role=button],[role=link],[role=checkbox],[role=menuitem],[role=tab],[role=switch]')) return false;
    var r = el.getBoundingClientRect();
    return r.width >= 4 && r.height >= 4 && r.width <= 480 && r.height <= 160;
  }

  // What an icon with no words is, from its class, id or icon name ("icon-close", <use href="#trash">, CloseIcon)
  var HINTS = [['close', 'close|dismiss|cancel|x-?(?:btn|button|icon)'], ['delete', 'delete|trash|bin|remove'], ['send', 'send'],
    ['menu', 'menu|hamburger|burger'], ['search', 'search|magnif\\w*'], ['more options', 'more|kebab|ellipsis|overflow|dots'],
    ['back', 'back|prev|previous|arrow-left|chevron-left'], ['next', 'next|forward|arrow-right|chevron-right'],
    ['share', 'share'], ['settings', 'settings|gear|cog'], ['play', 'play'], ['pause', 'pause'],
    ['expand', 'expand|chevron-down|caret-down'], ['collapse', 'collapse|chevron-up|caret-up'], ['like', 'like|heart|thumbs?-?up'],
    ['copy', 'copy'], ['edit', 'edit|pencil'], ['add', 'add|plus']].map(function (h) {
    return [h[0], new RegExp('(?:^|[^a-z])(?:' + h[1] + ')(?:[^a-z]|$)')];
  });

  function hint(el) {
    var parts = [el].concat(Array.prototype.slice.call(el.querySelectorAll('svg,use,i,span,img'), 0, 6)), w = [];
    parts.forEach(function (e) {
      ['id', 'class', 'data-testid', 'data-icon', 'icon', 'icon-name', 'name', 'href', 'xlink:href', 'src'].forEach(function (a) {
        var v = e.getAttribute(a);
        if (v) w.push(v);
      });
    });
    var words = w.join(' ').replace(/([a-z])([A-Z])/g, '$1-$2').toLowerCase();
    for (var i = 0; i < HINTS.length; i++) if (HINTS[i][1].test(words)) return HINTS[i][0] + ' (icon)';
    return '';
  }

  function labelled(el, attr) {
    var ids = el.getAttribute(attr || 'aria-labelledby');
    if (!ids) return '';
    var root = el.getRootNode ? el.getRootNode() : document; // (inside a web component the label is in there too)
    return ids.split(/\s+/).map(function (id) {
      var e = (root.getElementById ? root.getElementById(id) : null) || document.getElementById(id);
      return e ? e.innerText || e.textContent : '';
    }).join(' ');
  }

  // what the item says: its own words first, then what describes it
  function label(el) {
    var l = el.getAttribute('aria-label') || labelled(el);
    if (!l && el.labels && el.labels.length) l = el.labels[0].innerText;
    if (!l && el.tagName === 'INPUT' && /^(submit|button|reset)$/i.test(el.type)) l = el.value;
    if (!l && el.tagName !== 'INPUT' && el.tagName !== 'TEXTAREA' && el.tagName !== 'SELECT'
        && !(el.isContentEditable && B.secretish(el))) l = el.innerText;
    if (!l) l = el.getAttribute('placeholder') || el.getAttribute('title') || el.getAttribute('alt');
    if (!l) {
      var img = el.querySelector && el.querySelector('img[alt],[aria-label],svg title');
      if (img) l = img.getAttribute('alt') || img.getAttribute('aria-label') || img.textContent;
    }
    if (!l && el.tagName === 'INPUT' && el.type === 'image') l = el.alt;
    if ((!l || /^[×✕✖⨯]$/.test(clean(l))) && !/^(INPUT|TEXTAREA|SELECT)$/.test(el.tagName)) l = hint(el) || (l ? 'close' : '');
    if (!l) l = el.getAttribute('name') || el.id || '';
    return clean(l, 80);
  }

  function refOf(el) {
    var r = el.getAttribute('data-maya-ref');
    if (!r) {
      r = String(++B.seq);
      el.setAttribute('data-maya-ref', r);
    }
    return r;
  }

  // read() numbers items inside shadow roots too (web components, e.g. Reddit's forms): look there as well
  B.find = function (ref) {
    var sel = '[data-maya-ref="' + String(ref).replace(/[^0-9]/g, '') + '"]';
    return (function deep(root) {
      var el = root.querySelector(sel);
      if (el) return el;
      var all = root.querySelectorAll('*');
      for (var i = 0; i < all.length; i++) {
        if (all[i].shadowRoot && (el = deep(all[i].shadowRoot))) return el;
      }
      return null;
    })(document);
  };

  // Where items are on screen (CSS pixels of the viewport), for the marks the user sees; the first scrolled into view
  B.boxes = function (refs, reveal) {
    return refs.map(function (r, i) {
      var el = B.find(r);
      if (!el) return null;
      if (reveal && i === 0) el.scrollIntoView({block: 'center', behavior: 'instant'});
      var b = el.getBoundingClientRect();
      return {x: b.left, y: b.top, w: b.width, h: b.height};
    });
  };

  // Fields Maya never types into: passwords, one-time codes, payment details (the user does those)
  var SENSITIVE = /passw|passcode|kennwort|contrase|senha|пароль|mot de passe|one.?time|\botp\b|2fa|two.?factor|verification code|security code|confirmation code|sms code|login code|cvv|cvc|csc|card.?number|cardnum|cc.?num|credit.?card|expir|iban|routing number|sort code|kartennummer|numéro de carte|número de tarjeta|\bpin\b/i;
  B.sensitive = function (el) {
    if (el.tagName === 'INPUT' && (el.type || '').toLowerCase() === 'password') return 'password';
    var ac = (el.getAttribute('autocomplete') || '').toLowerCase();
    if (/current-password|new-password/.test(ac)) return 'password';
    if (/one-time-code/.test(ac)) return 'one-time code';
    if (/cc-|transaction/.test(ac)) return 'payment';
    var words = [el.name, el.id, el.getAttribute('aria-label'), el.getAttribute('placeholder'), el.labels && el.labels.length ? el.labels[0].innerText : '', labelled(el)].join(' ');
    var m = SENSITIVE.exec(words);
    if (!m) return null;
    return /passw|passcode|kennwort|contrase|senha|пароль|mot de passe|\bpin\b/i.test(m[0]) ? 'password'
      : /cvv|cvc|csc|card|cc.?num|expir|iban|routing|sort code|carte|tarjeta/i.test(m[0]) ? 'payment' : 'one-time code';
  };

  // As the phone app's secret boxes: these words about a card or a code are never quoted, though Maya may still type
  var SECRET_WORDS = /(?:^|[^\p{L}])(?:otp|cvv2?|cvc|csc|[mt]?\s?pin|upi|vpa|(?:virtual\s*)?payment\s*address|pass\s*(?:code|word|phrase)s?|card\s*holder|card|code|mm\s*[\/.\-–]?\s*yy(?:yy)?|कोड|குறியீடு)(?![\p{L}\p{M}])|one\s*time\s*(?:code|password|pin)/iu;
  B.secretish = function (el) {
    if (B.sensitive(el)) return true;
    var words = [el.name, el.id, el.getAttribute('aria-label'), el.getAttribute('placeholder'), el.getAttribute('title'),
      Array.prototype.map.call(el.labels || [], function (l) { return l.innerText || l.textContent; }).join(' '), labelled(el),
      labelled(el, 'aria-describedby'), el.getAttribute('aria-description')].join(' ');
    // (what describes a box can name a passcode or a card as well as its label does)
    return SENSITIVE.test(words) || SECRET_WORDS.test(words.replace(/([a-z0-9])([A-Z])/g, '$1 $2').replace(/([A-Z])([A-Z][a-z])/g, '$1 $2')
      .replace(/[_-]/g, ' '));
  };

  function describe(el, r) {
    var ref = refOf(el), out = '[' + ref + '] ' + r, l = label(el);
    if (l) out += ' "' + l.replace(/"/g, "'") + '"';
    var t = el.tagName;
    if (r === 'textbox' || r === 'searchbox') {
      var kind = B.sensitive(el);
      if (kind) out += ' (' + kind + ' field: the user fills it in)';
      else if (B.secretish(el)) out += ' (its words are hidden)';
      else {
        var v = el.isContentEditable ? el.innerText : el.value;
        if (v) out += ' value="' + clean(v, 60).replace(/"/g, "'") + '"';
      }
      if (t === 'INPUT' && el.type && !/^(text|search)$/i.test(el.type)) out += ' type=' + el.type;
    } else if (r === 'select') {
      var o = el.options[el.selectedIndex];
      if (o) out += ' selected="' + clean(o.text, 40) + '"';
      var opts = [];
      for (var i = 0; i < el.options.length && i < 25; i++) opts.push(clean(el.options[i].text, 30));
      out += ' options: ' + opts.join(' | ') + (el.options.length > 25 ? ' …' : '');
    } else if (r === 'checkbox' || r === 'radio' || r === 'switch') {
      var on = el.checked !== undefined ? el.checked : el.getAttribute('aria-checked') === 'true';
      out += on ? ' (checked)' : ' (unchecked)';
    } else if (r === 'link') {
      var h = el.getAttribute('href') || '';
      if (h && !/^(#|javascript:)/i.test(h)) out += ' -> ' + clean(h, 100);
    }
    if (el.disabled || el.getAttribute('aria-disabled') === 'true') out += ' (disabled)';
    return out;
  }

  // The whole page as lines of text, items as [ref] role "label"
  // images: each picture's address too (its src), for an agent that has to use the photos themselves
  B.read = function (images) {
    var lines = [], cur = '';
    function imgSrc(img) { // (not "src": walk's own var src, for frames, would hide it)
      var s = img.currentSrc || img.getAttribute('src') || img.getAttribute('data-src') || '';
      if (!s || /^data:/i.test(s)) return '';
      try { s = new URL(s, location.href).href; } catch (e) { return ''; }
      return s.length > 2000 ? '' : s; // (whole: a cut address doesn't load; too long to be of use, none)
    }
    function flush() {
      var s = clean(cur);
      if (s) lines.push(s);
      cur = '';
    }
    function walk(n, depth) {
      if (depth > 60) return;
      if (n.nodeType === 3) {
        cur += n.nodeValue;
        return;
      }
      if (n.nodeType === 11) {
        for (var s = n.firstChild; s; s = s.nextSibling) walk(s, depth + 1);
        return;
      }
      if (n.nodeType !== 1) return;
      if (SKIP[n.tagName.toUpperCase()]) {
        // a bare icon that's clicked (an <svg> with a handler) is an item; other drawings say nothing
        if (n.tagName.toUpperCase() === 'SVG' && shown(n) && role(n)) cur += ' ' + describe(n, role(n)) + ' ';
        return;
      }
      if (!shown(n)) return;
      var t = n.tagName;
      if (t === 'IFRAME') {
        var src = n.getAttribute('src') || '';
        var host = '';
        try { host = src ? new URL(src, location.href).host : ''; } catch (e) {}
        if (host && host !== location.host) {
          flush();
          lines.push('(embedded frame from ' + host + ': Maya can\'t read or use it; the user can, in the live view)');
        }
        return;
      }
      var r = role(n);
      if (r) {
        cur += ' ' + describe(n, r) + ' ';
        // a link or button that wraps a whole card: its label says enough (one with links or buttons inside is walked on)
        if (r !== 'button' && r !== 'link' || !n.querySelector('a[href],button,input,select,textarea')) {
          if (images) { // a card's photos are inside its link, which isn't walked below (walked, its images list themselves)
            var imgs = n.tagName === 'IMG' ? [n] : n.querySelectorAll('img'); // (a picture that is itself the button)
            for (var k = 0; k < imgs.length && k < 3; k++) { var u = imgSrc(imgs[k]); if (u) cur += ' (image src: ' + u + ') '; }
          }
          return;
        }
      }
      var disp = getComputedStyle(n).display;
      var block = BLOCK.test(disp) || t === 'BR' || /^H[1-6]$/.test(t);
      if (block) flush();
      if (/^H[1-6]$/.test(t) && !r) cur += '#'.repeat(+t[1]) + ' ';
      else if (t === 'LI' && !r) cur += '- ';
      if (t === 'IMG' && !r) {
        var alt = clean(n.getAttribute('alt'), 80), u2 = images ? imgSrc(n) : '';
        if (alt || u2) cur += ' (image' + (alt ? ': ' + alt : '') + (u2 ? ' src: ' + u2 : '') + ') ';
      }
      if (n.shadowRoot) for (var s = n.shadowRoot.firstChild; s; s = s.nextSibling) walk(s, depth + 1);
      for (var c = n.firstChild; c; c = c.nextSibling) walk(c, depth + 1);
      if (block || disp === 'table-cell') {
        if (disp === 'table-cell') cur += ' | ';
        else flush();
      }
    }
    walk(document.body || document.documentElement, 0);
    flush();
    // the same line again and again (menus repeated for mobile and desktop) once is enough
    var out = [], prev = null;
    for (var i = 0; i < lines.length; i++) {
      if (/^[-|#\s]*$/.test(lines[i])) continue; // an empty list item or table cell
      if (lines[i] !== prev) out.push(prev = lines[i]);
    }
    return out.join('\n');
  };

  // Screen facts for paying/deleting: title, visible dialogs, around the control, the visible
  // bottom of the window now, then the rest. Cut short only when a deciding band was not read.
  // A long page, many headings, a shortened long text, or a hidden dialog is not that.
  B.pageFacts = function (ref) {
    var MAX_NODES = 350, MAX_CHARS = 20000, MAX_HEADS = 24, MAX_BOTTOM = 40;
    var texts = [], chars = 0, truncated = false, missing = false, edits = [], unread = [];
    var SIGN_RE = /(?:pay|paid|payment|total|amount|order|checkout|upi|₹|rs\.?|card|cvv|\bpin\b|delete|unsubscribe|purchase|\bbuy\b|wallet|grand total|complete order|place order|रकम|राशि|தொகை)/ig;
    function add(s, band) {
      s = (s || '').replace(/\s+/g, ' ').trim();
      if (!s) return false;
      if (texts.length >= MAX_NODES || chars >= MAX_CHARS) return false;
      if (chars + s.length > MAX_CHARS) s = s.slice(0, MAX_CHARS - chars);
      if (!s) return false;
      texts.push({text: s, band: band || 'rest'});
      chars += s.length;
      return true;
    }
    function signBits(full) {
      var bits = [], seen = {};
      if (!full) return '';
      SIGN_RE.lastIndex = 0;
      var m;
      while ((m = SIGN_RE.exec(full))) {
        var i = Math.max(0, m.index - 32);
        var j = Math.min(full.length, m.index + m[0].length + 32);
        var w = full.slice(i, j).replace(/\s+/g, ' ').trim();
        if (w && !seen[w]) { seen[w] = 1; bits.push(w); }
        if (bits.length >= 16) break;
      }
      return bits.join(' ');
    }
    function addBand(full, band) {
      full = (full || '').replace(/\s+/g, ' ').trim();
      if (!full) return false;
      var signs = signBits(full);
      if (signs) add(signs, band);
      var pass = full.length > 400 ? full.slice(0, 400) : full;
      return add(pass, band) || !!signs;
    }
    function onScreen(node) {
      if (!node || !shown(node)) return false;
      var r = node.getBoundingClientRect();
      var vh = window.innerHeight || 0, vw = window.innerWidth || 0;
      return r.width > 0 && r.height > 0 && r.bottom > 0 && r.right > 0 && r.top < vh && r.left < vw;
    }
    function wholeWords(s) {
      s = String(s || '').replace(/([a-z])([A-Z])/g, '$1 $2').toLowerCase();
      return s.split(/[^a-z]+/).filter(Boolean);
    }
    function payCheckoutOrderTotal(s) {
      var p = wholeWords(s), i;
      for (i = 0; i < p.length; i++) {
        if (p[i] === 'payment' || p[i] === 'checkout' || p[i] === 'order' || p[i] === 'total' || p[i] === 'pay') return true;
      }
      return false;
    }
    function adOrVideoToken(s) {
      var p = wholeWords(s), i;
      for (i = 0; i < p.length; i++) {
        if (p[i] === 'ad' || p[i] === 'ads' || p[i] === 'advert' || p[i] === 'advertisement'
            || p[i] === 'video' || p[i] === 'player') return true;
      }
      return false;
    }
    function adOrVideoHost(host) {
      host = String(host || '').toLowerCase();
      if (host.indexOf('www.') === 0) host = host.slice(4);
      if (!host) return false;
      if (/^(?:.+\.)?adservice\.google\.(?:com|[a-z]{2}|co\.[a-z]{2}|com\.[a-z]{2})$/.test(host)) return true;
      var names = ['doubleclick.net','googlesyndication.com','googleadservices.com','googletagservices.com',
        '2mdn.net','adnxs.com','adsrvr.org','advertising.com','criteo.com','taboola.com','outbrain.com',
        'youtube.com','youtube-nocookie.com','youtu.be','vimeo.com','dailymotion.com'];
      for (var i = 0; i < names.length; i++) {
        if (host === names[i] || host.length > names[i].length && host.slice(-names[i].length - 1) === '.' + names[i]) return true;
      }
      return false;
    }
    function isAdOrVideo(el) {
      var src = el.src || (el.getAttribute && el.getAttribute('src')) || '';
      var id = el.id || '';
      var cls = (el.className && el.className.baseVal === undefined) ? String(el.className) : '';
      var title = (el.getAttribute && (el.getAttribute('title') || el.getAttribute('aria-label'))) || '';
      var host = '', path = src;
      try {
        if (src) {
          var u = new URL(src, location.href);
          host = u.hostname || '';
          path = u.pathname || '';
        }
      } catch (e) {}
      if (payCheckoutOrderTotal(id) || payCheckoutOrderTotal(cls) || payCheckoutOrderTotal(title)
          || payCheckoutOrderTotal(path) || payCheckoutOrderTotal(src)) return false;
      if (adOrVideoHost(host)) return true;
      return adOrVideoToken(id) || adOrVideoToken(cls) || adOrVideoToken(title) || adOrVideoToken(path);
    }
    function deepText(root) {
      var parts = [];
      function walk(node) {
        if (!node) return;
        if (node.nodeType === 3) { parts.push(node.nodeValue); return; }
        if (node.nodeType === 11) {
          for (var s = node.firstChild; s; s = s.nextSibling) walk(s);
          return;
        }
        if (node.nodeType !== 1) return;
        var tag = node.tagName;
        if (SKIP[tag]) return;
        if (node.shadowRoot) walk(node.shadowRoot);
        if (tag === 'IFRAME' || tag === 'FRAME') {
          var before = parts.length;
          try {
            var d = node.contentDocument;
            if (d && d.body) walk(d.body);
          } catch (e) {}
          if (parts.length === before) {
            var sd = srcdocText(node);
            if (sd) parts.push(sd);
          }
          return;
        }
        for (var c = node.firstChild; c; c = c.nextSibling) walk(c);
      }
      walk(root);
      return parts.join(' ').replace(/\s+/g, ' ').trim();
    }
    function frameDoc(iframe) {
      try { return iframe.contentDocument || null; } catch (e) { return null; }
    }
    /** Same-site srcdoc (and a file:// capture where contentDocument is empty) still holds totals. */
    function srcdocText(iframe) {
      var sd = iframe && iframe.getAttribute && iframe.getAttribute('srcdoc');
      if (!sd) return '';
      try {
        var d = document.implementation.createHTMLDocument('');
        d.documentElement.innerHTML = sd;
        return deepText(d.body || d.documentElement);
      } catch (e) {
        return String(sd).replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
      }
    }
    function frameText(iframe) {
      try {
        var d = frameDoc(iframe);
        if (d && d.body) {
          var t = deepText(d.body);
          if (t) return t;
        }
      } catch (e) {}
      return srcdocText(iframe);
    }
    function closedShadow(el) {
      if (!el || el.shadowRoot) return false;
      var tag = (el.tagName || '');
      if (tag.indexOf('-') < 0 && !el.getAttribute('is')) return false;
      if (el.childElementCount > 0) return false;
      var r = el.getBoundingClientRect();
      return r.width >= 24 && r.height >= 24 && onScreen(el);
    }
    function rectOf(el) {
      try { return el.getBoundingClientRect(); } catch (e) { return {left:0,top:0,right:0,bottom:0,width:0,height:0}; }
    }
    function nearRect(a, b, pad) {
      pad = pad || 80;
      return a.left < b.right + pad && b.left < a.right + pad && a.top < b.bottom + pad && b.top < a.bottom + pad;
    }
    function atBottom(r, vh) {
      return r.top >= vh * 0.7 && r.bottom > vh * 0.7;
    }
    function inDialog(el) {
      for (var n = el; n && n.nodeType === 1; n = n.parentElement) {
        if (n.getAttribute && (n.getAttribute('role') === 'dialog' || n.getAttribute('aria-modal') === 'true' || n.tagName === 'DIALOG')) return true;
      }
      return false;
    }
    var el = null;
    if (ref != null && ref >= 0) {
      el = B.find(ref);
      if (!el) missing = true;
    }
    var vh = window.innerHeight || 0, vw = window.innerWidth || 0;
    var elRect = el ? rectOf(el) : null;

    function bandOf(node) {
      var r = rectOf(node);
      if (inDialog(node) || (el && (node === el || (node.contains && node.contains(el))))) return 'dialog';
      if (elRect && nearRect(r, elRect, Math.max(80, elRect.width || 80))) return 'around';
      if (atBottom(r, vh)) return 'bottom';
      return 'rest';
    }
    function reportUnread(node, why) {
      if (!node || !onScreen(node)) return false;
      if (isAdOrVideo(node)) return false;
      var band = bandOf(node);
      unread.push({why: why, band: band});
      if (band !== 'rest') truncated = true;
      return true;
    }
    function forEachDeep(fn) {
      function walk(root) {
        if (!root || !root.querySelectorAll) return;
        var all = root.querySelectorAll('*');
        for (var i = 0; i < all.length; i++) {
          fn(all[i]);
          if (all[i].shadowRoot) walk(all[i].shadowRoot);
        }
      }
      walk(document);
    }

    forEachDeep(function (n) {
      var tag = n.tagName || '';
      if (tag === 'CANVAS') reportUnread(n, 'canvas');
      else if (closedShadow(n)) reportUnread(n, 'shadow');
      else if (tag === 'IFRAME' || tag === 'FRAME') {
        if (!onScreen(n)) return;
        var ft = frameText(n);
        var band = bandOf(n);
        if (ft) addBand(ft, band);
        else reportUnread(n, 'frame');
      }
    });

    var dialogs = document.querySelectorAll('[role="dialog"],[aria-modal="true"],dialog');
    for (var i = 0; i < dialogs.length; i++) {
      if (!onScreen(dialogs[i])) continue;
      var dtxt = deepText(dialogs[i]);
      if (dtxt) {
        if (!addBand(dtxt, 'dialog')) truncated = true;
      } else {
        truncated = true;
      }
    }
    function pageLikeAround(n) {
      if (!n || n === document.body || n === document.documentElement) return true;
      var tag = (n.tagName || '').toUpperCase();
      if (tag === 'ARTICLE' || tag === 'MAIN' || tag === 'SECTION' || tag === 'HTML' || tag === 'BODY') return true;
      var role = (n.getAttribute && n.getAttribute('role') || '').toLowerCase();
      if (role === 'main' || role === 'article' || role === 'document') return true;
      try {
        var r = n.getBoundingClientRect();
        var ah = window.innerHeight || 0, aw = window.innerWidth || 0;
        if (ah && r.height >= ah * 0.7) return true;
        if (ah && aw && r.width * r.height >= (aw * ah * 7) / 10) return true;
        if (elRect) {
          var ca = Math.max(1, elRect.width * elRect.height);
          var ch = Math.max(1, elRect.height);
          if (r.width * r.height >= ca * 8 && r.height >= ch * 4) return true;
        }
      } catch (e) {}
      return false;
    }
    function aroundSkip(el) {
      var skip = [el];
      var p = el.parentElement;
      if (p) {
        for (var si = 0; si < p.children.length; si++) {
          var k = p.children[si];
          if (k === el) continue;
          var kr = role(k);
          if (kr === 'button' || kr === 'link' || k.tagName === 'BUTTON'
              || (k.tagName === 'A' && k.getAttribute('href'))) skip.push(k);
        }
      }
      return skip;
    }
    function extraAround(node, skip) {
      var parts = [];
      function skipped(n) {
        for (var i = 0; i < skip.length; i++) if (skip[i] === n) return true;
        return false;
      }
      function walk(n) {
        if (!n || skipped(n)) return;
        if (n.nodeType === 3) { parts.push(n.nodeValue); return; }
        if (n.nodeType === 11) {
          for (var s = n.firstChild; s; s = s.nextSibling) walk(s);
          return;
        }
        if (n.nodeType !== 1) return;
        if (SKIP[n.tagName]) return;
        if (n.shadowRoot) walk(n.shadowRoot);
        for (var c = n.firstChild; c; c = c.nextSibling) walk(c);
      }
      walk(node);
      return parts.join(' ').replace(/\s+/g, ' ').trim();
    }
    function aroundRoot(el) {
      if (!el) return null;
      var form = el.closest && el.closest('form');
      if (form && form !== document.body && form !== document.documentElement) return form;
      var skip = aroundSkip(el);
      for (var n = el.parentElement; n; n = n.parentElement) {
        if (pageLikeAround(n)) continue;
        if (extraAround(n, skip)) return n;
      }
      return el.parentElement || el;
    }
    if (el) {
      var box = aroundRoot(el);
      var aroundTxt = box ? extraAround(box, aroundSkip(el)) : '';
      if (!aroundTxt && box) aroundTxt = deepText(box);
      if (aroundTxt) {
        if (!addBand(aroundTxt, 'around')) truncated = true;
      }
    }
    var bottomHas = false, bottomOk = false, bottomAllSigns = true;
    if (vh && document.body) {
      var nodes = document.body.querySelectorAll('button,a,span,p,label,li,h1,h2,h3,div');
      var cand = [];
      for (var j = 0; j < nodes.length; j++) {
        if (!shown(nodes[j])) continue;
        var r = nodes[j].getBoundingClientRect();
        if (r.width <= 0 || r.height <= 0) continue;
        // Overlaps the bottom 30%. Skip a full-page wrapper that starts in the top quarter
        // (a min-height article is not a pay dock). A sticky or fixed dock still starts low.
        if (r.bottom <= vh * 0.7 || r.top >= vh || r.top < vh * 0.25) continue;
        cand.push(nodes[j]);
      }
      var bits = [];
      var leaf = [];
      for (var a = 0; a < cand.length; a++) {
        var node = cand[a], inner = false;
        for (var b = 0; b < cand.length; b++) {
          if (a !== b && node.contains(cand[b])) { inner = true; break; }
        }
        if (inner) continue;
        leaf.push(node);
      }
      for (var li = 0; li < leaf.length; li++) {
        var node = leaf[li];
        var wfull = deepText(node);
        if (!wfull) {
          var own = '';
          for (var c = node.firstChild; c; c = c.nextSibling) {
            if (c.nodeType === 3) own += c.nodeValue;
          }
          wfull = own.replace(/\s+/g, ' ').trim();
        }
        var extra = signBits(wfull);
        if (wfull && !extra && wfull.length > 80 && leaf.length > MAX_BOTTOM) bottomAllSigns = false;
        var w = wfull;
        if (w.length > 80) {
          if (extra) bits.push(extra);
          w = w.slice(0, 80);
        }
        if (w && bits.length < MAX_BOTTOM) bits.push(w);
        else if (wfull && bits.length >= MAX_BOTTOM) {
          if (!extra) bottomAllSigns = false;
        }
      }
      if (cand.length) bottomHas = true;
      if (bits.length) bottomOk = add(bits.join(' '), 'bottom');
      if (leaf.length > MAX_BOTTOM && !bottomAllSigns) truncated = true;
    }
    if (bottomHas && !bottomOk) truncated = true;
    var heads = document.querySelectorAll('h1,h2,h3,[role=heading]');
    for (var h = 0; h < heads.length && h < MAX_HEADS; h++) add(heads[h].innerText, 'rest');
    var raw = document.body ? deepText(document.body) : '';
    var rawFlat = raw.replace(/\s+/g, ' ').trim();
    var restSigns = signBits(rawFlat);
    if (restSigns) add(restSigns, 'rest');
    add(rawFlat, 'rest');
    var inputs = document.querySelectorAll('input,textarea,[contenteditable=true]');
    for (var ei = 0; ei < inputs.length; ei++) {
      var inp = inputs[ei];
      if (!onScreen(inp)) continue;
      var ty = (inp.getAttribute('type') || inp.type || (inp.isContentEditable ? 'text' : 'text')).toLowerCase();
      if (ty === 'hidden' || ty === 'submit' || ty === 'button' || ty === 'reset' || ty === 'image' || ty === 'checkbox' || ty === 'radio') continue;
      if (ty === 'tel') ty = 'phone';
      if (ty === 'number') ty = inp.getAttribute('inputmode') === 'decimal' || inp.step && String(inp.step).indexOf('.') >= 0 ? 'decimal' : 'number';
      edits.push({
        type: ty,
        name: inp.getAttribute('name') || '',
        id: inp.id || '',
        hint: inp.getAttribute('placeholder') || inp.getAttribute('aria-label') || '',
        value: inp.isContentEditable ? (inp.innerText || '') : (inp.value || '')
      });
    }
    if (!document.body) missing = true;
    return {texts: texts, truncated: truncated, missing: missing, title: document.title || '', edits: edits, unread: unread};
  };

  B.signals = function () {
    var pw = false, f = document.querySelectorAll('input[type=password]');
    for (var i = 0; i < f.length; i++) if (shown(f[i]) && f[i].getBoundingClientRect().width > 0) pw = true;
    // only a challenge the user can see: many sign-in pages load an invisible reCAPTCHA that never asks anything
    function visible(x) {
      var r = x.getBoundingClientRect();
      return shown(x) && r.width >= 60 && r.height >= 40;
    }
    var frames = Array.prototype.filter.call(document.querySelectorAll('iframe'), function (x) {
      return visible(x) && !/size=invisible/i.test(x.src || '');
    }).map(function (x) { return x.src || ''; }).join(' ');
    var widget = Array.prototype.some.call(document.querySelectorAll('#challenge-form,#cf-challenge-running,.g-recaptcha,.h-captcha,#px-captcha'), visible);
    var text = clean(document.body ? document.body.innerText : '', 3000);
    var bot = /recaptcha|hcaptcha|challenges\.cloudflare|turnstile|arkoselabs|funcaptcha|captcha-delivery|px-captcha|geo\.captcha/i.test(frames)
      || /^just a moment/i.test(document.title) || widget
      || /verify (that )?you are (a )?human|are you a robot|unusual traffic|pardon our interruption|press (&|and) hold|checking your browser|confirm you are not a robot|bot detection/i.test(text);
    var blocked = /^(access denied|forbidden|403)/i.test(document.title) || /you don't have permission to access|request blocked|access to this page has been denied/i.test(text.slice(0, 600));
    return {login: pw, bot: bot, blocked: blocked};
  };

  // An item for a tap: where it is now (scrolled into view) and what it does
  // is a inside b, counting a web component's inner elements as inside it
  function within(a, b) {
    for (var n = a; n; n = n.parentNode || n.host) if (n === b) return true;
    return false;
  }

  B.target = function (ref) {
    var el = B.find(ref);
    if (!el) return {missing: true};
    el.scrollIntoView({block: 'center', inline: 'center', behavior: 'instant'});
    var rs = el.getClientRects(), r = rs.length ? rs[0] : el.getBoundingClientRect();
    var x = r.left + Math.min(r.width / 2, 40 + r.width / 4), y = r.top + r.height / 2;
    if (r.width < 80) x = r.left + r.width / 2;
    // the topmost element there, inside web components too (elementFromPoint stops at their outer element)
    var hit = document.elementFromPoint(x, y), covered = null;
    while (hit && hit.shadowRoot) {
      var inner = hit.shadowRoot.elementFromPoint(x, y);
      if (!inner || inner === hit) break;
      hit = inner;
    }
    if (hit && hit !== el && !within(hit, el) && !within(el, hit)) {
      var h = hit;
      while (h && !role(h)) h = h.parentElement;
      covered = h ? describe(h, role(h)) : clean(hit.innerText || hit.tagName, 60);
    }
    var form = el.form || el.closest('form');
    var submits = el.tagName === 'BUTTON' ? (el.type || 'submit').toLowerCase() === 'submit' && !!form
      : el.tagName === 'INPUT' && /^(submit|image)$/i.test(el.type);
    var pay = false, del = false, formBits = '';
    if (form) {
      formBits = clean((form.getAttribute('action') || '') + ' ' + (form.id || '') + ' ' + (form.getAttribute('name') || ''), 200);
      var fs = form.querySelectorAll('input,select');
      for (var i = 0; i < fs.length; i++) if (B.sensitive(fs[i]) === 'payment') pay = true;
      if (/delete[-_]?account|close[-_]?account|deactivate|erase[-_]?account|unregister|account.*(?:delete|deactivat|clos|eras)|(?:delete|deactivat|clos|eras).*account/i.test(formBits)) del = true;
    }
    var m = messageFacts(el);
    // (only a button that doesn't say what it does needs them: no name, or a short word such as "OK")
    // (the mark is taken for every button: a long-named Send beside a box whose words are hidden needs it too)
    var all = unsentWords(form), noName = nameless(el), names = isPress(el) ? spoken(el) : [];
    var short_ = [label(el)].concat(names).some(function (s) { return s.replace(/[^\p{L}]/gu, '').length <= 40; });
    var words = noName || short_ ? all : [];
    return {
      nameless: noName, press: isPress(el), eid: idOf(el), names: names, unsent: words.length, unsentText: words.length === 1 ? words[0] : '', unsentMark: all.mark,
      x: x, y: y, w: r.width, h: r.height, covered: covered, label: label(el), role: role(el) || el.tagName.toLowerCase(),
      ids: clean([el.id, el.getAttribute('name'), el.getAttribute('data-testid'), el.className && el.className.baseVal === undefined ? el.className : ''].join(' '), 200),
      title: clean(el.getAttribute('title') || el.getAttribute('aria-label')
        || (/^(INPUT|TEXTAREA)$/.test(el.tagName) && !/^(submit|button|reset)$/i.test(el.type) && B.secretish(el) ? '' : el.value) || '', 60),
      submits: submits, payForm: pay, deleteForm: del, form: formBits, secret: B.secretish(el),
      href: el.getAttribute('href') || '',
      disabled: !!(el.disabled || el.getAttribute('aria-disabled') === 'true' || el.getAttribute('aria-busy') === 'true'),
      // composer that belongs to this control — never the focused search field
      draft: m.draft,
      message: m.draft,
      to: m.to,
      subject: m.subject,
      body: m.body,
      composerCount: m.count,
      mail: m.mail,
      search: m.search,
      focusedIsComposer: m.focusedIsComposer,
      focusedIsSearch: m.focusedIsSearch,
      focusedText: m.focusedText,
      focusedMultiline: m.focusedMultiline,
      focusedMailField: m.focusedMailField
    };
  };

  // What is written around an item, nearest first, each wider than the one before, up to the pop-up it stands in (or
  // the page), for Consent.java. Left out: a short link or button on its own (a "Privacy policy" at the foot of a page).
  // tick: a box this would tick (true) or untick (false); null for none.
  B.notice = function (ref) {
    var el = B.find(ref);
    if (!el) return {near: [], tick: null, popup: false};
    var MOST = 8000;
    function around(root) {
      var lines = [], cur = '', links = true, total = 0;
      function flush() {
        var t = clean(cur, 4000);
        if (t && !(links && t.length <= 40)) { lines.push(t); total += t.length; }
        cur = '';
        links = true;
      }
      function walk(n, link) {
        if (total > MOST) return;
        if (n.nodeType === 3) {
          if (n.nodeValue.trim()) { cur += n.nodeValue; if (!link) links = false; } else cur += ' ';
          return;
        }
        if (n.nodeType !== 1 && n.nodeType !== 11) return;
        if (n === el && !box) return;
        var inline = true;
        if (n.nodeType === 1) {
          if (/^(SCRIPT|STYLE|NOSCRIPT|TEMPLATE|INPUT|TEXTAREA|SELECT|SVG|IFRAME)$/i.test(n.tagName) || !shown(n)) return;
          link = link || /^(A|BUTTON)$/.test(n.tagName) || /^(button|link)$/i.test(n.getAttribute('role') || '');
          inline = n.tagName !== 'BR' && /^(inline|contents)$/.test(getComputedStyle(n).display);
        }
        if (!inline) flush();
        for (var c = (n.shadowRoot || n).firstChild; c; c = c.nextSibling) walk(c, link);
        if (!inline) flush();
      }
      walk(root, false);
      flush();
      return {lines: lines, total: total};
    }
    var control = el.tagName === 'LABEL' && el.control ? el.control : el, tick = null;
    if (control.tagName === 'INPUT' && control.type === 'checkbox') tick = !control.checked;
    else if (/^(checkbox|switch)$/i.test(control.getAttribute('role') || '')) tick = control.getAttribute('aria-checked') !== 'true';
    var box = tick !== null, near = [], last = -1, popup = false;
    for (var n = el.parentNode, i = 0; n && n !== document && i < 40; n = n.parentNode || n.host, i++) {
      if (n.nodeType !== 1) { if (!n.host) break; continue; }
      if (n === document.documentElement) break;
      var a = around(n);
      if (a.total > last && a.lines.length) { near.push(a.lines); last = a.total; }
      if (/^(dialog|alertdialog)$/i.test(n.getAttribute('role') || '') || n.getAttribute('aria-modal') === 'true' || n.tagName === 'DIALOG'
        || a.total <= 3000 && /^(fixed|sticky)$/.test(getComputedStyle(n).position)) { popup = true; break; }
      if (a.total > MOST) break;
    }
    return {near: near, tick: tick, popup: popup};
  };

  function fieldBlob(n) {
    return ((n.name || '') + ' ' + (n.id || '') + ' ' + (n.getAttribute('placeholder') || '') + ' '
      + (n.getAttribute('aria-label') || '') + ' ' + (n.getAttribute('autocomplete') || '')).toLowerCase();
  }

  function isSearchField(n) {
    if (!n || n === document.body) return false;
    var blob = fieldBlob(n);
    return n.getAttribute('role') === 'searchbox' || (n.type || '').toLowerCase() === 'search'
      || /(?<!re)search|query|^q$|suche|recherche|buscar/i.test(blob); // a "Research title" isn't one
  }

  function isRecipientField(n, blob) {
    return /^(to|cc|bcc|recipient|email)$/i.test((n.name || n.id || '').trim())
      || /(?:^|[_:.-])(?:to|cc|bcc|recipient|email)(?:$|[_:.-])/i.test(blob)
      || (n.type || '').toLowerCase() === 'email';
  }

  function isSubjectField(blob) {
    return /(?:^|[_:.-])subject(?:$|[_:.-])/.test(blob) || /\bsubject\b/.test(blob);
  }

  function isNamedComposer(blob) {
    return /message|compose|caption|reply|chat|sms|type a message|संदेश|செய்தி|body/.test(blob);
  }

  // Checkbox, radio, file, button, submit, image, range, color, date/time, number, tel, url,
  // password and hidden are never a composer. A textarea or editable area always is.
  function isNeverComposer(n) {
    var tag = (n.tagName || '').toUpperCase();
    if (tag === 'TEXTAREA' || n.isContentEditable) return false;
    if (tag !== 'INPUT') return true;
    var t = (n.type || 'text').toLowerCase();
    return /^(checkbox|radio|file|button|submit|image|range|color|hidden|password|number|tel|url|date|datetime-local|datetime|month|week|time)$/.test(t);
  }

  function isStrongComposer(n, blob) {
    return (n.tagName || '').toUpperCase() === 'TEXTAREA' || !!n.isContentEditable || isNamedComposer(blob);
  }

  // Shown textarea, editable area, or named message field. Receiver and subject are not composers.
  function isShownStrongComposer(n) {
    if (!n || !shown(n) || B.sensitive(n) || isSearchField(n) || isNeverComposer(n)) return false;
    var blob = fieldBlob(n);
    if (isRecipientField(n, blob) || isSubjectField(blob)) return false;
    return isStrongComposer(n, blob);
  }

  function strongComposerCount() {
    var nodes = document.querySelectorAll('input,textarea,[contenteditable=true]');
    var n = 0;
    for (var i = 0; i < nodes.length; i++) if (isShownStrongComposer(nodes[i])) n++;
    return n;
  }

  // Mirrored from Guard.SEND_WORDS, Guard.SEND_ID_WORDS, ScreenDecision.SEND_LIKE_WORDS.
  var MAYA_SEND_WORDS = 'send|send now|post|publish|share now|tweet|reply|reply all|envoyer|envoi|publier|partager maintenant|répondre|répondre à tous|senden|absenden|posten|veröffentlichen|antworten|enviar|publicar|responder|inviare|invia|pubblica|rispondi|verzenden|versturen|verstuur|plaatsen|publiceren|beantwoorden|wyślij|opublikuj|odpowiedz|отправить|опубликовать|ответить|надіслати|відправити|опублікувати|відповісти|gönder|paylaş|yayınla|yanıtla|भेजें|भेजो|भेजना|सेंड|सेंड करें|मैसेज भेजें|संदेश भेजें|ईमेल भेजें|पोस्ट करें|जवाब दें|bhejo|bhejein|bhejna|bhej do|bhej den|send karo|send karein|message bhejo|msg bhejo|sandesh bhejo|email bhejo|mail bhejo|அனுப்பு|அனுப்புக|அனுப்பவும்|அனுப்புங்கள்|செய்தி அனுப்பு|மின்னஞ்சல் அனுப்பு|பதில் அனுப்பு|anuppu|anuppavum|anuppungal|anupunga|send pannu|send seyyavum|msg anuppu|message anuppu|seithi anuppu|mail anuppu|email anuppu|kirim|balas|送信|送信する|投稿|投稿する|返信|보내기|전송|게시|답장|发送|发布|回复|إرسال|ارسال|أرسل|رد|gửi|gửi đi|đăng(?! nhập| ký| xuất)|đăng bài|trả lời';
  var MAYA_SEND_IDS = 'send|sendbutton|post|reply';
  var MAYA_SEND_LIKE = 'send|भेजें|भेजो|अनुरोध|அனுப்பு|அனுப்பவும்';
  var SEND_CONTROLS = 'button,input[type=submit],input[type=image],input[type=button],[role=button]';
  var SEND_LIKE_RE = new RegExp('^[\\P{L}]*(' + MAYA_SEND_LIKE + ')[\\P{L}]*$', 'iu');
  var SEND_WORD_RE = new RegExp('^[\\P{L}]*(' + MAYA_SEND_WORDS + ')(?![\\p{L}\\p{M}])', 'iu');
  var SEND_ID_RE = new RegExp('(^|\\s)(' + MAYA_SEND_IDS + ')(\\s|$)', 'i');

  function isSendLikeLabel(s) {
    s = String(s || '').replace(/^\s+|\s+$/g, '');
    if (!s) return false;
    return SEND_LIKE_RE.test(s) || SEND_WORD_RE.test(s) || SEND_ID_RE.test(s);
  }

  function visibleControlLabel(el) {
    if (!el) return '';
    var aria = (el.getAttribute && el.getAttribute('aria-label') || '').replace(/^\s+|\s+$/g, '');
    var title = (el.getAttribute && el.getAttribute('title') || '').replace(/^\s+|\s+$/g, '');
    var value = (el.value || '').replace(/^\s+|\s+$/g, '');
    var alt = (el.getAttribute && el.getAttribute('alt') || '').replace(/^\s+|\s+$/g, '');
    var text = (el.innerText || el.textContent || '').replace(/^\s+|\s+$/g, '');
    return aria || title || value || alt || text;
  }

  function sendLikeControl(el) {
    if (!el) return false;
    var parts = [
      visibleControlLabel(el),
      el.getAttribute && el.getAttribute('aria-label'),
      el.getAttribute && el.getAttribute('title'),
      el.value,
      el.getAttribute && el.getAttribute('alt'),
      el.id,
      label(el)
    ];
    for (var i = 0; i < parts.length; i++) {
      if (isSendLikeLabel(parts[i])) return true;
    }
    return false;
  }

  function tellsWhat(s) {
    var t = (s || '').trim();
    if (!t || /^(button|image|img|icon|graphic|picture|null|undefined|unlabell?ed.*)$/i.test(t)) return false;
    return /^[×✕✖✗⨯❌←‹⋮]$/.test(t) || /\p{L}/u.test(t); // (a number alone, a count of files say, tells nothing)
  }

  // Nothing people can see or hear says what this does. A class, id or name that Maya guesses from doesn't count:
  // the page's author chose it, and nobody reads it.
  function nameless(el) {
    return isPress(el) && !spoken(el).length;
  }

  // which element this is, kept off the page: one drawn again that reads the same gets another
  function idOf(el) {
    B.ids = B.ids || new WeakMap();
    var id = B.ids.get(el);
    if (!id) B.ids.set(el, id = Math.random().toString(36).slice(2));
    return id;
  }

  function isPress(el) {
    var tag = (el.tagName || '').toUpperCase();
    if (/^(TEXTAREA|SELECT)$/.test(tag) || el.isContentEditable) return false;
    return tag !== 'INPUT' || /^(submit|button|reset|image)$/i.test(el.type);
  }

  // inside the item, is e kept from both sight and hearing?
  // e or something around it is kept from being heard, through web components too
  function quiet(e) {
    for (var n = e; n; n = n.parentElement || (n.getRootNode && n.getRootNode().host)) {
      if (n.getAttribute('aria-hidden') === 'true') return true;
    }
    return false;
  }

  function unseen(e, top) {
    var inside = true; // (a button kept from hearing keeps its pictures' names from it too)
    for (var n = e; n; n = n.parentElement) {
      if (n.getAttribute('aria-hidden') === 'true') return true;
      if (n === top) inside = false;
      if (!inside || n.tagName.toLowerCase() === 'title') continue; // (an SVG's title is never drawn, always heard)
      var s = getComputedStyle(n);
      if (s.display === 'none' || s.visibility === 'hidden') return true;
    }
    return false;
  }

  // An icon font draws a word such as "arrow_forward" as a picture: nobody reads that word
  var ICON_CLASS = /(?:^|\s)(?:(?:google-)?material-(?:icons|symbols)|google-symbols|mat-ligature-font)/i;
  function iconWord(e) {
    for (var n = e; n; n = n.parentElement) if (ICON_CLASS.test(n.getAttribute('class') || '')) return true;
    return /material (?:icons|symbols)|google symbols/i.test(getComputedStyle(e).fontFamily);
  }

  // the words drawn on an item, without the names of icons
  function seenText(el) {
    var icons = false, out = '', walk = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
    for (var t = walk.nextNode(); t; t = walk.nextNode()) {
      var p = t.parentElement, s = getComputedStyle(p);
      if (!t.nodeValue.trim()) { out += ' '; continue; }
      if (iconWord(p)) { icons = true; out += ' '; continue; }
      if (!p.getClientRects().length || s.visibility !== 'visible') continue;
      out += s.display === 'inline' ? t.nodeValue : ' ' + t.nodeValue + ' ';
    }
    return icons ? out : el.innerText;
  }

  // the names people can see or hear on an item and on what is shown inside it
  function spoken(el) {
    var press = el.tagName === 'INPUT', hushed = quiet(el);
    var parts = [el.getAttribute('title'),
      // (a picture's value is on no screen; a submit button given no words is drawn with the browser's own "Submit")
      press ? (el.type === 'image' ? '' : el.type === 'submit' && !el.hasAttribute('value') ? 'Submit' : el.value) : seenText(el)];
    // (kept from hearing, the names only a screen reader would say are said to nobody)
    if (!hushed) parts.push(el.getAttribute('aria-label'), labelled(el), el.getAttribute('alt'));
    if (el.labels && el.labels.length) parts.push(seenText(el.labels[0]));
    Array.prototype.slice.call(el.querySelectorAll('img[alt],[aria-label],[title],svg title'), 0, 40).forEach(function (e) {
      if (!hushed && !unseen(e, el)) parts.push(e.getAttribute('alt') || e.getAttribute('aria-label') || e.getAttribute('title') || e.textContent);
    });
    return parts.filter(tellsWhat).map(function (p) { return clean(p, 60); });
  }

  function onPage(n) {
    return shown(n) && n.getClientRects().length > 0;
  }

  // a name's words: camel case, "_" and "-" are word breaks
  function nameWords(s) {
    return (s || '').replace(/([a-z0-9])([A-Z])/g, '$1 $2').replace(/([A-Z])([A-Z][a-z])/g, '$1 $2').replace(/[_-]/g, ' ').trim().toLowerCase();
  }

  // "Search", "Search jobs", "site_search_input": the name of a box that searches ("Job search goals" only mentions
  // one). As searchBoxName in SafetyNet.java.
  var SEARCH_BOX = new RegExp('^(?:(?:google(?:\\s?app)?|gh|rs|site|web|header|nav|top|main|global|mobile|desktop|page|app|home|toolbar|menu|action|open|edit|et|input|txt|text|field|form|product|quick|my|the)\\s+)*'
    + 'search(?:$|\\s*(?:box|bar|field|input|term|text|query|view)s?(?![\\p{L}\\p{M}])|'
    + '[^\\p{L}](?!\\s*(?:goals?|history|experiences?|strategy|plans?|notes?|criteria|preferences?|reasons?|summary|status|details|description|progress|results?|requirements?)(?![\\p{L}\\p{M}])))', 'iu');
  function isSearchName(n) {
    var seen = [n.getAttribute('placeholder'), n.getAttribute('aria-label')].map(nameWords);
    if (seen.some(function (s) { return /(?<!re)search/.test(s) && !SEARCH_BOX.test(s); })) return false;
    return seen.concat(nameWords(n.getAttribute('name')), nameWords(n.id)).some(function (s) { return SEARCH_BOX.test(s); });
  }

  // Does a hidden input hold something a person wrote? By its name ("message", "postBody"), or because it reads as
  // words. Tokens, ids and settings, which nearly every form carries, don't count.
  var DRAFT_NAME = /^(?:message|msg|comment|caption|reply|body|text|content|note|notes|description|title|subject|review|feedback|draft|story|answer|recipient|email)$/;
  function carriesDraft(n) {
    var v = (n.value || '').trim();
    if (!v || /^(?:true|false|on|off|null|undefined)$/i.test(v)) return false;
    if (/\p{L}\S*\s+(?:\S+\s+)*?\S*\p{L}/u.test(v) || /(?!\p{Script=Latin})\p{L}/u.test(v)) return true;
    return [n.name, n.id].some(function (s) {
      var w = nameWords(s).split(/[^\p{L}]+/u).filter(Boolean);
      return DRAFT_NAME.test(w[w.length - 1] || '') || /^(?:to|cc|bcc|post)$/.test(w.join(' '));
    });
  }

  // form: the button's own, which sends its boxes from hidden steps too
  function mayHoldAPost(n, form) {
    if (!onPage(n) && !(form && n.form === form && !n.matches(':disabled'))) return false;
    // (a preview step carries what was written on in a hidden input)
    if (n.tagName === 'INPUT' && n.type === 'hidden') return !!form && n.form === form && carriesDraft(n);
    // a button sends the whole form: a subject, a receiver, a number or a code counts too
    var type = n.tagName === 'INPUT' ? (n.type || '').toLowerCase() : '';
    if (/^(button|submit|reset|image|checkbox|radio|file|hidden|range|color)$/.test(type)) return false;
    // ("Search access code" takes a code even as a search box; a month box may hold a card's expiry)
    if (B.secretish(n)) return true;
    if (!/^(|text|email|tel|number|url|password)$/.test(type)) return false;
    var blob = fieldBlob(n);
    if (isNamedComposer(blob)) return true;
    return !(n.getAttribute('role') === 'searchbox' || isSearchName(n) || (n.getAttribute('name') || '') === 'q');
  }

  // The words waiting in the page's own writing boxes, inside web components and same-site frames too
  function unsentWords(form) {
    var out = [], seen = [];
    (function deep(root) {
      if (!root || !root.querySelectorAll) return;
      Array.prototype.forEach.call(root.querySelectorAll('*'), function (n) {
        if (n.shadowRoot) deep(n.shadowRoot);
        if (n.tagName === 'IFRAME') {
          try { deep(n.contentDocument); } catch (e) {}
        }
        if (n.isContentEditable && n.parentElement && n.parentElement.isContentEditable) return;
        if (!/^(INPUT|TEXTAREA)$/.test(n.tagName) && !n.isContentEditable) return;
        if (!mayHoldAPost(n, form)) return;
        var v = fieldValue(n);
        // a box about a card or a code may still be a chat: it counts, its words are never shown (nor a hidden box's)
        if (!v) return;
        out.push(B.secretish(n) || !onPage(n) ? '' : v);
        seen.push(n.isContentEditable ? (n.innerText || '') : (n.value || '')); // (as typed: a space counts)
      });
    })(document);
    // Did a box change while Maya was asking? The words are compared here, exactly, and stay here: what goes out is
    // a number that moves whenever they differ, with a part of its own for each load of the page.
    var all = JSON.stringify(seen);
    if (all !== B.markText) {
      B.markText = all;
      B.markSeq = (B.markSeq || 0) + 1;
    }
    B.markNonce = B.markNonce || Math.random().toString(36).slice(2);
    out.mark = out.length ? '#' + out.length + ':' + B.markNonce + '.' + B.markSeq : '';
    return out;
  }

  function isUnlabelledButton(el) {
    return !visibleControlLabel(el);
  }

  function sendLikeIn(root, el) {
    if (sendLikeControl(el)) return true;
    if (!root || !root.querySelectorAll) return false;
    var bs = root.querySelectorAll(SEND_CONTROLS);
    for (var i = 0; i < bs.length; i++) {
      if (sendLikeControl(bs[i])) return true;
    }
    return false;
  }

  function cannotTellChat(root) {
    if (!root || !root.querySelectorAll) return false;
    var bs = root.querySelectorAll(SEND_CONTROLS);
    var unlabelled = false, labelled = false;
    for (var i = 0; i < bs.length; i++) {
      if (sendLikeControl(bs[i])) return false;
      if (isUnlabelledButton(bs[i])) unlabelled = true;
      else labelled = true;
    }
    return unlabelled && !labelled;
  }

  function isTextComposerField(n) {
    if (!n || !shown(n) || isNeverComposer(n) || isSearchField(n)) return false;
    var blob = fieldBlob(n);
    if (isRecipientField(n, blob) || isSubjectField(blob)) return false;
    var tag = (n.tagName || '').toUpperCase();
    if (tag === 'TEXTAREA' || n.isContentEditable) return true;
    if (tag !== 'INPUT') return false;
    var t = (n.type || 'text').toLowerCase();
    return t === 'text' || t === '';
  }

  function textFieldCount(root) {
    if (!root || !root.querySelectorAll) return 0;
    var nodes = root.querySelectorAll('input,textarea,[contenteditable=true]');
    var n = 0;
    for (var i = 0; i < nodes.length; i++) if (isTextComposerField(nodes[i])) n++;
    return n;
  }

  function areaPageLike(n) {
    if (!n || n === document.body || n === document.documentElement) return true;
    var tag = (n.tagName || '').toUpperCase();
    if (tag === 'ARTICLE' || tag === 'MAIN' || tag === 'SECTION' || tag === 'HTML' || tag === 'BODY') return true;
    var role = (n.getAttribute && n.getAttribute('role') || '').toLowerCase();
    if (role === 'main' || role === 'article' || role === 'document') return true;
    try {
      var r = n.getBoundingClientRect();
      var ah = window.innerHeight || 0, aw = window.innerWidth || 0;
      if (ah && r.height >= ah * 0.7) return true;
      if (ah && aw && r.width * r.height >= (aw * ah * 7) / 10) return true;
    } catch (e) {}
    return false;
  }

  function composerRoot(el) {
    var form = el.form || (el.closest && el.closest('form'));
    if (form && !areaPageLike(form)) return form;
    for (var n = el.parentElement; n; n = n.parentElement) {
      if (areaPageLike(n)) continue;
      return n;
    }
    return el.parentElement || el;
  }

  function fieldValue(n) {
    var val = n.isContentEditable ? (n.innerText || '') : (n.value || '');
    return val.replace(/\s+/g, ' ').trim();
  }

  // A composer is a textarea, an editable area, or a named message field. Checkbox, radio, file,
  // button, number, tel, url, password, hidden and date/time inputs never are. An unnamed text
  // input is one only when it is the only text field and the root has a send-like control, or
  // when that field sits beside an unlabelled icon (cannot tell: ask). Named wins unnamed in
  // the same area. Search is never a composer. Mail keeps to, subject and body. The mail fields
  // of the whole page belong to this control only when its own composer is a multi-line one and
  // the only strong composer on the page; else only the fields in its form or area count.
  function messageFacts(el) {
    var root = composerRoot(el);
    var er = el.getBoundingClientRect();
    var inputs = document.querySelectorAll('input,textarea,[contenteditable=true]');
    var found = [], mailFields = [];
    var to = '', subject = '', body = '';
    var active = document.activeElement;
    for (var i = 0; i < inputs.length; i++) {
      var n = inputs[i];
      if (!shown(n)) continue;
      if (B.sensitive(n)) continue;
      var blob = fieldBlob(n);
      if (isSearchField(n)) continue;
      var secret = !!B.secretish(n);
      var val = fieldValue(n);
      var inRoot = within(n, root);
      if (isRecipientField(n, blob)) {
        if (val) mailFields.push({kind: 'to', val: secret ? '' : val, inRoot: inRoot});
        continue;
      }
      if (isSubjectField(blob)) {
        if (val) mailFields.push({kind: 'subject', val: secret ? '' : val, inRoot: inRoot});
        continue;
      }
      if (isNeverComposer(n)) continue;
      var nr = n.getBoundingClientRect();
      var row = nr.bottom >= er.top - Math.max(er.height, 48) && nr.top <= er.bottom + Math.max(er.height, 48);
      var strong = isStrongComposer(n, blob);
      if (strong || inRoot || row) {
        found.push({n: n, val: val, secret: secret, named: strong, inRoot: inRoot, row: row, strong: strong});
        if (strong && val && /message|compose|caption|reply|chat|sms|body|संदेश|செய்தி/.test(blob)) {
          mailFields.push({kind: 'body', val: secret ? '' : val, inRoot: inRoot});
        }
      }
    }
    function select(pred) {
      var out = [];
      for (var j = 0; j < found.length; j++) if (pred(found[j])) out.push(found[j]);
      return out;
    }
    var pick = select(function (c) { return c.inRoot && c.row; });
    if (!pick.length) pick = select(function (c) { return c.inRoot; });
    if (!pick.length) pick = select(function (c) { return c.named; });
    if (!pick.length) pick = select(function (c) { return c.row; });
    var strongPick = select(function (c) {
      for (var s = 0; s < pick.length; s++) if (pick[s] === c && c.strong) return true;
      return false;
    });
    if (strongPick.length) pick = strongPick;
    else {
      var only = pick.length === 1 && textFieldCount(root) === 1
        && (sendLikeIn(root, el) || cannotTellChat(root));
      if (!only) pick = [];
    }
    var filled = [];
    for (var k = 0; k < pick.length; k++) if (pick[k].val) filled.push(pick[k]);
    var count, draft, chosen = null;
    if (filled.length === 1) {
      count = 1; chosen = filled[0]; draft = chosen.secret ? '' : chosen.val;
    } else if (filled.length > 1) {
      count = filled.length; draft = '';
    } else if (pick.length === 1) {
      count = 1; chosen = pick[0]; draft = '';
    } else {
      count = pick.length; draft = '';
    }
    var ownsPage = !!(chosen && chosen.strong && strongComposerCount() === 1
      && ((chosen.n.tagName || '').toUpperCase() === 'TEXTAREA' || chosen.n.isContentEditable));
    var addressed = false; // a filled To or Subject, shown or not
    for (var m = 0; m < mailFields.length; m++) {
      var mf = mailFields[m];
      if (!ownsPage && !mf.inRoot) continue;
      if (mf.kind !== 'body') addressed = true;
      if (mf.kind === 'to') to = to && mf.val ? to + ',' + mf.val : to || mf.val;
      else if (mf.kind === 'subject') subject = mf.val;
      else body = mf.val;
    }
    if (chosen && !body) body = chosen.secret ? '' : chosen.val || '';
    var focusedIsComposer = false;
    if (active) {
      if (chosen && active === chosen.n) focusedIsComposer = true;
      else {
        for (var f = 0; f < pick.length; f++) if (pick[f].n === active) { focusedIsComposer = true; break; }
      }
    }
    var focusedIsSearch = isSearchField(active);
    var focusedText = '';
    var focusedMultiline = false;
    var focusedMailField = false;
    if (active && active !== document.body) {
      var atag = (active.tagName || '').toUpperCase();
      focusedMultiline = atag === 'TEXTAREA' || !!active.isContentEditable;
      var ablob = fieldBlob(active);
      focusedMailField = isRecipientField(active, ablob) || isSubjectField(ablob);
      if (!B.secretish(active)) focusedText = fieldValue(active);
    }
    return {
      count: count, draft: draft, to: to, subject: subject, body: body,
      mail: addressed, search: isSearchField(el),
      focusedIsComposer: focusedIsComposer, focusedIsSearch: focusedIsSearch,
      focusedText: focusedText, focusedMultiline: focusedMultiline,
      focusedMailField: focusedMailField
    };
  }

  // Did the next click reach the item? A page that re-draws under the pointer between the press and the release (a
  // text box losing its focus re-renders the form) loses the click: no click event reaches the item.
  B.armClick = function (ref) {
    var el = B.find(ref);
    if (B.clickWatch) window.removeEventListener('click', B.clickWatch, true);
    B.clickHit = false;
    B.clickWatch = function (e) {
      if (el && e.composedPath().indexOf(el) >= 0) B.clickHit = true;
    };
    window.addEventListener('click', B.clickWatch, true);
  };

  // An item the page drew again (a new element, without its number): the one shown with the same role and label
  // gets the number back. False when there's none, or more than one.
  B.adopt = function (ref, r, l) {
    if (B.find(ref)) return true;
    var found = [];
    (function deep(root) {
      var all = root.querySelectorAll('*');
      for (var i = 0; i < all.length && found.length < 2; i++) {
        var e = all[i];
        if (!e.hasAttribute('data-maya-ref') && role(e) === r && label(e) === l && shown(e) && e.getClientRects().length) found.push(e);
        if (e.shadowRoot) deep(e.shadowRoot);
      }
    })(document);
    if (found.length !== 1) return false;
    found[0].setAttribute('data-maya-ref', String(ref));
    return true;
  };

  // true or false once armed on this page; null when it's a new page (the click went somewhere)
  B.clickReached = function () {
    if (!B.clickWatch) return null;
    window.removeEventListener('click', B.clickWatch, true);
    B.clickWatch = null;
    return B.clickHit;
  };

  // Ready an item for typing: focused, its text selected (to be replaced) or the cursor at its end
  B.focus = function (ref, append) {
    var el = B.find(ref);
    if (!el) return {missing: true};
    var r = role(el);
    if (r === 'select') return {select: true};
    // a text box can carry another role (Google's search box is a textarea with role=combobox)
    var editable = el.tagName === 'TEXTAREA' || el.isContentEditable
      || (el.tagName === 'INPUT' && !/^(checkbox|radio|submit|button|file|range|image|reset|hidden)$/i.test(el.type));
    if (r !== 'textbox' && r !== 'searchbox' && !editable) {
      return {notField: true, label: label(el), role: r || el.tagName.toLowerCase()};
    }
    var kind = B.sensitive(el);
    if (kind) return {sensitive: kind, label: label(el)};
    el.scrollIntoView({block: 'center', behavior: 'instant'});
    el.focus();
    if (el.isContentEditable) {
      var range = document.createRange();
      range.selectNodeContents(el);
      if (append) range.collapse(false);
      var sel = getSelection();
      sel.removeAllRanges();
      sel.addRange(range);
    } else if (append) {
      try { el.setSelectionRange(el.value.length, el.value.length); } catch (e) {}
    } else {
      try { el.select(); } catch (e) {}
    }
    var bits = fieldBits(el, r);
    var formBits = bits.form, pay = bits.payForm, del = bits.deleteForm;
    return {ok: true, label: bits.label, ids: bits.ids, multiline: bits.multiline, search: bits.search, submitLabel: bits.submitLabel, form: formBits, payForm: pay, deleteForm: del, value: bits.value, to: bits.to, subject: bits.subject, body: bits.body, message: bits.message, composerCount: bits.composerCount, mail: bits.mail, focusedIsComposer: bits.focusedIsComposer, focusedIsSearch: bits.focusedIsSearch, focusedText: bits.focusedText, focusedMultiline: bits.focusedMultiline, focusedMailField: bits.focusedMailField};
  };

  // Same facts as focus, without focusing, selecting, or scrolling.
  B.fieldRead = function (ref) {
    var el = B.find(ref);
    if (!el) return {missing: true};
    var r = role(el);
    var editable = el.tagName === 'TEXTAREA' || el.isContentEditable
      || (el.tagName === 'INPUT' && !/^(checkbox|radio|submit|button|file|range|image|reset|hidden)$/i.test(el.type));
    if (r !== 'textbox' && r !== 'searchbox' && !editable) {
      return {missing: true, replaced: true, label: label(el), role: r || el.tagName.toLowerCase()};
    }
    var bits = fieldBits(el, r);
    return {ok: true, label: bits.label, ids: bits.ids, multiline: bits.multiline, search: bits.search, submitLabel: bits.submitLabel, form: bits.form, payForm: bits.payForm, deleteForm: bits.deleteForm, secret: bits.secret, value: bits.value, to: bits.to, subject: bits.subject, body: bits.body, message: bits.message, composerCount: bits.composerCount, mail: bits.mail, focusedIsComposer: bits.focusedIsComposer, focusedIsSearch: bits.focusedIsSearch, focusedText: bits.focusedText, focusedMultiline: bits.focusedMultiline, focusedMailField: bits.focusedMailField};
  };

  function fieldBits(el, r) {
    var form = el.form || el.closest('form'), btn = null, pay = false, del = false, formBits = '';
    if (form) {
      formBits = clean((form.getAttribute('action') || '') + ' ' + (form.id || '') + ' ' + (form.getAttribute('name') || ''), 200);
      var fs = form.querySelectorAll('input,select,textarea');
      for (var i = 0; i < fs.length; i++) if (B.sensitive(fs[i]) === 'payment') pay = true;
      if (/delete[-_]?account|close[-_]?account|deactivate|erase[-_]?account|unregister|account.*(?:delete|deactivat|clos|eras)|(?:delete|deactivat|clos|eras).*account/i.test(formBits)) del = true;
      var bs = form.querySelectorAll(SEND_CONTROLS);
      for (var i = 0; i < bs.length; i++) {
        var b = bs[i];
        if (b.tagName === 'BUTTON' && (b.type || 'submit').toLowerCase() !== 'submit') continue;
        btn = label(b);
        break;
      }
    }
    var search = r === 'searchbox' || el.getAttribute('role') === 'searchbox' || /search|query|^q$|suche|recherche|buscar/i.test((el.name || '') + ' ' + (el.id || '') + ' ' + (el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('placeholder') || ''))
      || !!(form && /search/i.test(form.getAttribute('role') || form.getAttribute('action') || ''));
    var value = el.isContentEditable ? (el.innerText || '') : (el.value || '');
    var to = '';
    if (form) {
      var rec = form.querySelectorAll('input,textarea,[contenteditable=true]');
      var parts = [];
      for (var j = 0; j < rec.length; j++) {
        var n = rec[j];
        var blob = ((n.name || '') + ' ' + (n.id || '') + ' ' + (n.getAttribute('autocomplete') || '') + ' ' + (n.getAttribute('aria-label') || '') + ' ' + (n.type || '')).toLowerCase();
        if (n === el) continue;
        if (/^(to|cc|bcc|recipient|email)$/i.test((n.name || n.id || '').trim()) || /(?:^|[_:.-])(?:to|cc|bcc|recipient|email)(?:$|[_:.-])/i.test(blob) || (n.type || '').toLowerCase() === 'email') {
          var v = n.isContentEditable ? (n.innerText || '') : (n.value || '');
          if (v) parts.push(v.replace(/\s+/g, ' ').trim());
        }
      }
      to = parts.join(',');
    }
    var ids = clean((el.id || '') + ' ' + (el.getAttribute('name') || '') + ' ' + (el.className || ''), 120);
    var m = messageFacts(el);
    return {label: label(el), ids: ids, multiline: el.tagName === 'TEXTAREA' || el.isContentEditable,
      search: search || m.search, submitLabel: btn, form: formBits, payForm: pay, deleteForm: del,
      secret: B.secretish(el), value: value, to: to || m.to, subject: m.subject, body: m.body, message: m.draft,
      composerCount: m.count, mail: m.mail, focusedIsComposer: m.focusedIsComposer,
      focusedIsSearch: m.focusedIsSearch, focusedText: m.focusedText,
      focusedMultiline: m.focusedMultiline, focusedMailField: m.focusedMailField};
  }

  // Pick an option of a select by its text or value
  B.choose = function (ref, want) {
    var el = B.find(ref);
    if (!el || el.tagName !== 'SELECT') return {missing: true};
    var w = clean(want).toLowerCase(), pick = -1;
    for (var i = 0; i < el.options.length; i++) {
      var t = clean(el.options[i].text).toLowerCase();
      if (t === w || el.options[i].value.toLowerCase() === w) { pick = i; break; }
      if (pick < 0 && t.indexOf(w) >= 0) pick = i;
    }
    if (pick < 0) return {none: true};
    el.selectedIndex = pick;
    el.dispatchEvent(new Event('input', {bubbles: true}));
    el.dispatchEvent(new Event('change', {bubbles: true}));
    return {chosen: clean(el.options[pick].text, 60)};
  };
})();
