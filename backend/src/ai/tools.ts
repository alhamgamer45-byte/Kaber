// Mirrors the allowlist in android/core Tools.kt. The app re-validates everything.
const str = (description: string) => ({ type: 'string', description });
const int = (minimum: number, maximum: number) => ({ type: 'integer', minimum, maximum });
const pick = (...values: string[]) => ({ type: 'string', enum: values });
const tool = (name: string, description: string, properties: Record<string, unknown> = {}, required: string[] = []) =>
  ({ name, description, input_schema: { type: 'object', properties, required } });

const recipient = {
  contact_name: str('Name or nickname as saved in the phone, in Latin script unless the user clearly saves names in another script'),
  phone_number: str('Only if the user dictated a number'),
};
const streams = pick('media', 'ring', 'notification', 'alarm');

export const TOOLS = [
  tool('open_app', 'Open an installed app by its visible name', { app_name: str('e.g. YouTube') }, ['app_name']),
  tool('search_contact', 'Check whether a contact exists', { name: str('Contact name') }, ['name']),
  tool('dial_contact', 'Call someone. The app confirms first and normally just opens the dialer', recipient),
  tool('prepare_sms', 'Prefill an SMS. The user presses Send', { ...recipient, message: str('Message text') }, ['message']),
  tool('prepare_whatsapp_message', 'Prefill a WhatsApp chat. The user presses Send', { ...recipient, message: str('Message text') }, ['message']),
  tool('set_brightness', 'Set screen brightness', { percent: int(0, 100) }, ['percent']),
  tool('adjust_brightness', 'Raise or lower brightness', { direction: pick('up', 'down'), step: int(1, 100) }, ['direction']),
  tool('set_volume', 'Set a volume level', { stream: streams, percent: int(0, 100) }, ['percent']),
  tool('adjust_volume', 'Step, mute or unmute volume', { stream: streams, direction: pick('up', 'down', 'mute', 'unmute') }, ['direction']),
  tool('toggle_flashlight', 'Control the torch', { state: pick('on', 'off', 'toggle') }, ['state']),
  tool('open_settings_panel', 'Open a settings screen. This does NOT change the setting', {
    panel: pick('wifi', 'bluetooth', 'internet', 'nfc', 'volume', 'battery', 'display', 'location', 'do_not_disturb', 'settings'),
  }, ['panel']),
  tool('open_system_screen', 'Open camera, gallery or dialer', { screen: pick('camera', 'gallery', 'dialer') }, ['screen']),
  tool('create_alarm', 'Set an alarm in the clock app (24-hour time)', { hour: int(0, 23), minute: int(0, 59), label: str('Optional') }, ['hour', 'minute']),
  tool('create_timer', 'Start a countdown timer', { seconds: int(1, 86400), label: str('Optional') }, ['seconds']),
  tool('create_reminder', 'Notify the user later (timing is approximate). Call get_current_time first for clock times', { in_minutes: int(1, 525600), text: str('Reminder') }, ['in_minutes', 'text']),
  tool('create_calendar_event', 'Open a prefilled calendar event for the user to save', {
    title: str('Title'), start: str('Local time, YYYY-MM-DDTHH:MM'), duration_minutes: int(5, 1440), location: str('Optional'),
  }, ['title', 'start']),
  tool('get_battery_status', 'Battery level and charging state'),
  tool('get_device_info', 'Phone model and Android version'),
  tool('get_current_time', 'Current local date and time on the phone'),
  tool('get_weather', 'Live weather for a named city. Ask for the city if unknown', { place: str('City') }, ['place']),
  tool('start_web_research', 'Live web search with sources. Required for news and anything time-sensitive', {
    topic: str('What to research'), mode: pick('quick', 'standard', 'deep'),
  }, ['topic']),
  tool('create_mission', 'Run 2 to 8 actions as one tracked mission the user can watch, pause, cancel or retry. Use it only when a request needs several actions; use the single tool for one action. Each step is {tool, args} using phone tools (or save_memory). Calls, messages, reminders and memory saves ask the user for approval first. It starts the mission; it does not finish it, so never say it is done.', {
    title: str('Short title'), request: str('The original request, short'),
    steps: { type: 'array', minItems: 2, maxItems: 8, items: { type: 'object', properties: { tool: str('Another tool name'), args: { type: 'object' } }, required: ['tool'] } },
  }, ['title', 'steps']),
  tool('get_mission_status', 'Status of the current or latest mission, with real step results'),
  tool('pause_mission', 'Pause the running mission after its current step'),
  tool('resume_mission', 'Resume a paused mission'),
  tool('cancel_mission', 'Cancel the running mission'),
  tool('retry_mission_step', 'Retry the failed or unfinished steps of the latest mission'),
  tool('save_memory', 'Save something ONLY when the user explicitly asks you to remember it. Never save passwords, OTPs, card or bank details. The user is asked to confirm.', {
    category: pick('preference','language','command','alias','project','study_work','note','context'), title: str('Short label'), content: str('What to remember'),
  }, ['title', 'content']),
  tool('search_memory', 'Search what the user asked you to remember', { query: str('Search words') }, ['query']),
  tool('update_memory', 'Change the content of a saved memory (user confirms)', { title: str('Title of the memory'), content: str('New content') }, ['title', 'content']),
  tool('delete_memory', 'Delete a saved memory (user confirms)', { title: str('Title of the memory') }, ['title']),
  tool('list_memories', 'List saved memories', { category: pick('preference','language','command','alias','project','study_work','note','context') }),
  tool('create_routine', 'Save a reusable routine of 1 to 8 phone actions the user can run by name (user confirms)', {
    name: str('Routine name'), icon: pick('bolt','school','bedtime','wb_sunny','fitness_center','work','home','music_note','star'),
    phrases: { type: 'array', items: str('Voice phrase') }, steps: { type: 'array', minItems: 1, maxItems: 8, items: { type: 'object', properties: { tool: str('A phone tool name'), args: { type: 'object' } }, required: ['tool'] } },
  }, ['name', 'steps']),
  tool('edit_routine', 'Change a routine: rename, replace steps or voice phrases (user confirms)', {
    name: str('Current routine name'), new_name: str('New name'), phrases: { type: 'array', items: str('Voice phrase') }, steps: { type: 'array', minItems: 1, maxItems: 8, items: { type: 'object', properties: { tool: str('A phone tool name'), args: { type: 'object' } }, required: ['tool'] } },
  }, ['name']),
  tool('run_routine', 'Run one of the user\'s saved routines by name, e.g. "Study mode", "Night mode", "Morning mode"', { name: str('Routine name') }, ['name']),
  tool('pause_routine', 'Pause or re-enable a routine', { name: str('Routine name'), paused: { type: 'boolean' } }, ['name']),
  tool('delete_routine', 'Delete a routine (user confirms)', { name: str('Routine name') }, ['name']),
  tool('list_routines', 'List the user\'s routines'),
  tool('get_daily_briefing', 'Read the user\'s daily briefing (calendar and tasks)', { speak: { type: 'boolean' } }),
  tool('show_pending_tasks', 'Show tasks the user is tracking'),
  tool('remember', 'Save a fact ONLY when the user explicitly asks you to remember it. For contact nicknames use key "nickname:<nickname>" and the real contact name as value', {
    key: str('Short label'), value: str('Value'),
  }, ['key', 'value']),
];
