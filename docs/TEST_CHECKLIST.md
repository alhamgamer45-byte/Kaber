# Manual test checklist (run on a real phone)

1. Fresh install: no crash, permissions page explains each permission.
2. Backend off: status shows Server unreachable (not Online); Retry works.
3. Wrong token: shows key/token problem. Right token: Connected.
4. "Call mummy" with Contacts allowed: confirm card, then dialer/call.
5. Contacts denied: picker opens; chosen contact goes to dialer.
6. Hindi/Hinglish: "mummy ko call karo", "रवि को कॉल करो".
7. Two contacts with same name: picker lists both.
8. WhatsApp: message is prefilled, never sent.
9. SMS: prefilled, never sent.
10. Flashlight, brightness, volume, alarm, timer, battery.
11. Open another app by voice; a second command still works.
12. Research: answer shows sources; links open.
13. Markdown/code render; copy, retry, read-aloud, stop speech.
14. Floating bubble: enable, go to another app, drag, edge snap, tap opens panel.
15. Panel mic works on your Android version (note result; unverified by author).
16. Revoke overlay permission: bubble disappears. Stop notification removes it.
17. Force-stop the app: bubble gone (expected); reopen app restores it if enabled.
18. Cold start: splash plays once (about 4 s), no flicker at the hand-off, mascot/wordmark never cropped, tap skips. Rotate or navigate: it does not replay. Backend off: it still completes. Animation scale 0: it is skipped.

## KABIR 3.0 (physical device)
19. Say "start study mode": checklist appears, each step ticks, brightness is verified, timer exists in the Clock app.
20. Pause during a mission, check nothing new runs, Resume, then try Cancel on another run: remaining steps show skipped.
21. Ask: "text mum I'm late and set brightness 30": mission asks approval first; SMS is only prefilled, never sent.
22. Routines: create one with "brightness 30" and "open YouTube", say its phrase with Wi-Fi off: it runs offline.
23. Memory: add a preference, an ongoing task, try saving "my pin is 1234" (must be refused), delete one item, delete all.
24. Share a screenshot, an image and a PDF to Kabir: explain, summarize, extract. Try a file over 5 MB (clear error). Server off: clear error.
25. Daily briefing: with and without a city, with Calendar permission denied (briefing still works, says calendar not provided), spoken on/off.
26. Study: explain, quiz (answer right and wrong), plan, revise with a PDF attached.
27. Notifications: off by default. Enable Android access, allow one app only, post notifications from it and from another app. Summarize includes only the allowed app. Send yourself a fake OTP message from an allowed app: it must not appear.
28. Fallback: put a wrong ANTHROPIC_API_KEY on the server with a good Gemini key: chat still answers and the app shows "Claude was unavailable, so Gemini answered."
29. Backend off: Retry shows Server unreachable; torch, volume, routines and saved aliases still work.

## KABIR 3.0 part 2 (physical device)
30. Say "study mode": Missions page shows the plan, an approval card appears for the reminder, steps tick, COMPLETED only at the end.
31. Pause mid-mission, close and reopen the app: shown as cancelled with "Interrupted", never completed. Retry failed steps runs only unfinished steps.
32. Revoke Brightness access, run Study mode: step fails with the permission message, later steps skipped. Grant, Retry: finishes.
33. Say "remember that my chemistry exam is on 12 January": confirm card; decline saves nothing; accept shows it in Memory with dates.
34. Ask about the exam: answer uses it. Ask something unrelated: it is not sent (backend logs show no memory text).
35. Edit, delete (confirmations), search, category filter, export, Clear all, switch Use memory off: saves refused.
36. Try saving "my password is abc123" and "OTP 482913": refused.
37. Create routine "Gym" with 3 actions, reorder, change a slider, save. Run from list and by voice. Pause it: voice no longer triggers.
38. Schedule a routine 2 minutes ahead: notification arrives (may be late on battery saver); tapping runs it. Delete it: no notification.
39. Enable a shortcut flag: long-press the app icon, shortcut runs it.
40. Backend off: "pause mission", "mission status", "study mode", "remember that ..." still work.
41. SMS/WhatsApp in a mission: approval first, only prefilled, never sent.
