import { ApiError, fetchJson, type Fetch } from './http.ts';

// Open-Meteo: free for non-commercial use, no key. https://open-meteo.com
export async function weather(f: Fetch, place: string) {
  if (!place || place.length > 80) throw new ApiError(400, 'place must be 1 to 80 characters.');
  const geo = await fetchJson(f, 'The weather service', `https://geocoding-api.open-meteo.com/v1/search?count=1&name=${encodeURIComponent(place)}`);
  const at = geo?.results?.[0];
  if (!at) throw new ApiError(404, `I couldn't find a place called ${place}.`);
  const data = await fetchJson(f, 'The weather service',
    `https://api.open-meteo.com/v1/forecast?latitude=${at.latitude}&longitude=${at.longitude}&timezone=auto&forecast_days=1` +
    '&current=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m' +
    '&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max');
  const c = data?.current, d = data?.daily;
  if (!c || !d) throw new ApiError(502, 'The weather service sent incomplete data.');
  return {
    summary: `${at.name}, ${at.country ?? ''} at ${c.time}: ${c.temperature_2m}°C (feels ${c.apparent_temperature}°C), ` +
      `humidity ${c.relative_humidity_2m}%, wind ${c.wind_speed_10m} km/h. Today ${d.temperature_2m_min[0]} to ${d.temperature_2m_max[0]}°C, ` +
      `rain chance ${d.precipitation_probability_max[0] ?? 'unknown'}%. Source: Open-Meteo.`,
  };
}
