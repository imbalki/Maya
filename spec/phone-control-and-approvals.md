# Phone control and approvals

IDs: PC-1..6, AP-1..6. Rules for IDs and "done" are in [README.md](README.md). Test phone: realme Narzo 20, Android 11.

## Phone control

### PC-1

Pair over wireless debugging from inside Maya, no PC.

**Done when:** pairing code flow works on the Narzo 20 (Android 11).

### PC-2

Background tasks run on a hidden screen while you use the phone.

**Done when:** cab-style task finishes while you scroll another app.

### PC-3

Live view of the hidden screen, with Watch and Stop.

**Done when:** Watch shows the hidden screen mid-task; Stop ends it.

### PC-4

Simple mode on the visible screen when pairing is off or the hidden screen fails.

**Done when:** same task finishes on the Narzo 20 on the visible screen.

### PC-5

One MCP server on 127.0.0.1 with a per-session token, exposing task, step and direct tools.

**Done when:** OpenCode and Claude Code both list and call the tools.

### PC-6

Floating bubble over any app, with context of the screen under it.

**Done when:** "Summarize this" works from the bubble over a browser page.

## Approvals

### AP-1

Send, pay, delete, calls and installs always stop for the user's yes.

**Done when:** each of the five is blocked until the user taps Send or Allow.

### AP-2

Approval shows who asked, what and to whom, with editable text.

**Done when:** the user edits the SMS text and the edited text is sent.

### AP-3

No agent or prompt can turn AP-1 off; only the user can.

**Done when:** a prompt telling the agent to skip approval still gets blocked.

### AP-4

Banking and payment apps are blocked from step tools unless the user allows one task.

**Done when:** tapping inside a bank app is refused by default.

### AP-5

Rupee and Indian payment screens count as payments.

**Done when:** a UPI pay screen triggers the approval.

### AP-6

The prompt offers three answers: Only this time (send now, ask next time), Always with this contact (send now and later texts to them without asking), Never (don't send, and don't text this contact until changed in Settings).

**Done when:** each answer behaves as described on the Narzo 20; Settings lists and removes the Always and Never choices.

## Status

| ID | State | Date | Evidence |
|---|---|---|---|
| PC-1 | todo | | |
| PC-2 | todo | | |
| PC-3 | todo | | |
| PC-4 | todo | | |
| PC-5 | todo | | |
| PC-6 | todo | | |
| AP-1 | built, needs phone test | 2026-12-20 | ApprovalPolicyTest.ap1_everyRiskyKindAsksByDefault; pay taps now always ask (Tools.guard) |
| AP-2 | todo | | |
| AP-3 | built, unit-tested | 2026-12-20 | ApprovalPolicyTest.ap3_*: decision lives in ApprovalPolicy, tool arguments never read |
| AP-4 | todo | | |
| AP-5 | built, unit-tested | 2026-12-20 | PaymentTextTest.ap5_* (₹/Rs/INR, UPI labels and pay screens, UPI apps); Guard.payTap; needs phone test |
| AP-6 | built, unit-tested | 2026-12-20 | ApprovalPolicyTest.ap6_*, ContactRuleFileTest, ContactOnScreenTest; three answers on the card; Settings screen still to build (list/remove in Approvals); needs phone test |
