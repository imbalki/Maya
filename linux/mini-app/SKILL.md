---
name: mini-app
description: Build or change a mini app or home-screen widget for the user (an expense tracker, a habit counter, a petrol log...). You write it as a small web app; Maya saves it, runs it in a sandbox and puts its widget on the home screen. Use this, not the android-app skill, unless the user asks for an Android app (APK).
---

# Mini apps and widgets

A mini app is a small single-page web app that Maya runs itself, in a sandboxed WebView with **no network**. Maya
also draws its home-screen widget from the app's data. You write the files; Maya's phone tools save and run them:

- `list_mini_apps`: the user's mini apps (id, name).
- `read_mini_app {id}`: an app's files, to change it.
- `save_mini_app {files: {name: text}, id?}`: save a new app (no id) or a change (its id; only the files you change).
- `check_mini_app {id}`: loads it in a hidden screen and reports JavaScript errors. Fix and save again until it is ok.
- `open_mini_app {id}`: opens it for the user.
- `pin_mini_app {id}`: asks the home screen to add its widget (ask the user first with `ask`).

## Files

- `manifest.json`:
  `{"id":"expense-tracker","name":"Expense tracker","description":"one line","version":1,"network":false,
  "share":{"accepts":"image/*","label":"Add a screenshot"},"widget":{"title":"Expenses","lines":[...]}}`
  `share` only if the app takes pictures shared to it. A widget line:
  `{"label":"This month","op":"sum","field":"amount","period":"month","date":"date","prefix":"₹"}`;
  `op`: count, sum, avg, min, max, last, first; `period`: all, today, week, month, year (by the row's `date`, YYYY-MM-DD);
  `with`: a second field after a last/first value. Up to 4 lines.
- `index.html`: `<link rel="stylesheet" href="style.css">` and `<script src="app.js"></script>` at the end of body.
  No CDN, no web fonts, nothing from the network.
- `app.js`: one plain script: no import/export, no modules, no top-level await.
- `style.css`, and `data.json`: `{"rows":[]}`.

## window.maya (Maya's bridge, there before app.js runs)

- `maya.rows()`, `maya.getData()`, `maya.setData(obj)`: the app's data, saved by Maya at once.
- `maya.addRow(obj)` returns the saved row (with `id` and `added`); `maya.updateRow(id, fields)`; `maya.deleteRow(id)`.
- `await maya.pickImage()`: a picture's path in the app's folder (use it in `<img src>`), or null.
- `await maya.ocr(path)`: the text in that picture (read by the user's own model).
- `await maya.askModel(prompt)`: the user's model's answer (ask for JSON only when you want fields; parse in try/catch).
- `maya.onShare(fn)`: `fn(path)` for a picture the user shared to the app ("Add to a Maya mini app").
- `maya.toast(text)`, `maya.exportCsv(name)`, `maya.setWidget({title, lines:[...]})` (optional own widget lines).

There is nothing else: no fetch, no messages, calls or contacts. Make every button work, show errors in plain words
(try/catch around each await), list newest first, and let rows be edited and deleted.
