/**
 * API Test Client for WeatherEngine backend
 */
const BASE_URL = process.env.BASE_URL || 'https://weatherengine-backend.onrender.com';

class TestClient {
  constructor(baseUrl = BASE_URL) {
    this.baseUrl = baseUrl.replace(/\/+$/, '');
  }

  async request(method, path, options = {}) {
    const { body, token, headers = {}, timeout = 15000 } = options;
    const url = `${this.baseUrl}${path.startsWith('/') ? path : '/' + path}`;

    const reqHeaders = {
      Accept: 'application/json',
      ...headers
    };

    if (token) {
      reqHeaders.Authorization = token.startsWith('Bearer ') ? token : `Bearer ${token}`;
    }

    let payload = undefined;
    if (body !== undefined) {
      if (typeof body === 'string') {
        payload = body;
        if (!reqHeaders['Content-Type']) reqHeaders['Content-Type'] = 'application/json';
      } else {
        payload = JSON.stringify(body);
        reqHeaders['Content-Type'] = 'application/json';
      }
    }

    const controller = new AbortController();
    const timeoutId = setTimeout(() => controller.abort(), timeout);

    const start = performance.now();
    try {
      const res = await fetch(url, {
        method,
        headers: reqHeaders,
        body: payload,
        signal: controller.signal
      });

      const durationMs = Math.round(performance.now() - start);
      clearTimeout(timeoutId);

      const contentType = res.headers.get('content-type') || '';
      let resBody = null;
      let rawText = '';
      try {
        rawText = await res.text();
        if (rawText.trim().length > 0) {
          try {
            resBody = JSON.parse(rawText);
          } catch {
            resBody = rawText;
          }
        }
      } catch (e) {
        rawText = `Failed to read body: ${e.message}`;
      }

      return {
        status: res.status,
        statusText: res.statusText,
        headers: Object.fromEntries(res.headers.entries()),
        contentType,
        body: resBody,
        rawText,
        durationMs,
        url
      };
    } catch (err) {
      clearTimeout(timeoutId);
      const durationMs = Math.round(performance.now() - start);
      return {
        status: err.name === 'AbortError' ? 408 : 0,
        statusText: err.message,
        headers: {},
        contentType: '',
        body: null,
        rawText: err.message,
        durationMs,
        url,
        error: err
      };
    }
  }

  get(path, options) { return this.request('GET', path, options); }
  post(path, body, options = {}) { return this.request('POST', path, { ...options, body }); }
  put(path, body, options = {}) { return this.request('PUT', path, { ...options, body }); }
  delete(path, options) { return this.request('DELETE', path, options); }
  options(path, options) { return this.request('OPTIONS', path, options); }
}

module.exports = { TestClient, BASE_URL };
