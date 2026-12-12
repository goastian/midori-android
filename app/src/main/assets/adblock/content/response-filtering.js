"use strict";

const MidoriResponses = (() => {
  const maxBytes = 256 * 1024;
  const maxStreams = 2;
  const bufferTimeoutMs = 200;
  const transformTimeoutMs = 200;
  const entries = new Map();
  const responseTypes = new Set(["main_frame", "sub_frame", "script", "stylesheet", "xmlhttprequest"]);
  const headersAllowed = new Set(["refresh", "set-cookie", "nel", "report-to", "reporting-endpoints"]);
  let activeStreams = 0;
  let replacementHosts = new Set();
  let worker;
  let workerTask;

  function startWorker() {
    if (worker) return true;
    try {
      const instance = new Worker(browser.runtime.getURL("response-worker.js"));
      worker = instance;
      instance.onmessage = ({ data }) => {
        if (worker !== instance) return;
        const finish = workerTask;
        workerTask = null;
        finish?.(data instanceof ArrayBuffer && data.byteLength <= maxBytes ? data : null);
      };
      instance.onerror = event => {
        if (worker !== instance) return;
        console.warn("Midori could not run the response worker", event.message);
        resetWorker();
      };
      return true;
    } catch (error) {
      console.warn("Midori could not create the response worker", String(error));
      return false;
    }
  }

  function transform(body, html, replace, complete) {
    if (workerTask || !startWorker()) return false;
    try {
      const timer = setTimeout(resetWorker, transformTimeoutMs);
      workerTask = result => {
        clearTimeout(timer);
        complete(result);
      };
      worker.postMessage({ body, html, replace, maxBytes }, [body]);
      return true;
    } catch {
      resetWorker();
      return false;
    }
  }

  function resetWorker() {
    worker?.terminate();
    worker = null;
    const finish = workerTask;
    workerTask = null;
    finish?.(null);
  }

  function attach(id, entry, selection = null) {
    entry.trace("attach", Boolean(selection));
    if (activeStreams >= maxStreams) return;
    let stream;
    try {
      stream = browser.webRequest.filterResponseData(id);
    } catch (error) {
      console.warn("Midori could not attach the response stream", String(error));
      return;
    }
    activeStreams++;
    const chunks = [];
    let size = 0;
    let bufferTimer = setTimeout(bypass, 1500);
    let started = false;
    let stopped = false;
    let done = false;
    let writeFailed = false;

    function release() {
      if (done) return false;
      done = true;
      activeStreams--;
      clearTimeout(bufferTimer);
      entry.body = null;
      if (!entry.headersPending) entries.delete(id);
      return true;
    }

    function finish(output, latest) {
      if (!release()) return;
      entry.trace("finish", output?.byteLength, size, stopped, stream.status);
      try {
        if (output !== null) {
          stream.write(output);
        } else {
          for (const chunk of chunks) stream.write(chunk);
          if (latest) stream.write(latest);
        }
      } catch {
        writeFailed = true;
      } finally {
        chunks.length = 0;
        try {
          if (stopped || writeFailed) stream.close();
          else stream.disconnect();
        } catch {}
      }
    }

    function bypass() {
      entry.trace("bypass", started, Boolean(selection), stream.status);
      if (started) {
        finish(null);
      } else if (release()) {
        stream.onstart = () => {
          try { stream.disconnect(); } catch {}
        };
      }
    }

    entry.body = {
      cancel: bypass,
      select: value => { selection = value; },
    };
    stream.onstart = () => {
      started = true;
      entry.trace("start", Boolean(selection), entry.current(), stream.status);
      if (!selection || !entry.current()) finish(null);
    };
    stream.ondata = ({ data }) => {
      entry.trace("data", data.byteLength);
      if (done) return;
      if (!selection || !entry.current() || size + data.byteLength > maxBytes || chunks.length >= 128) {
        finish(null, data);
        return;
      }
      if (!chunks.length) {
        clearTimeout(bufferTimer);
        bufferTimer = setTimeout(() => finish(null), bufferTimeoutMs);
      }
      chunks.push(data);
      size += data.byteLength;
    };
    stream.onstop = () => {
      entry.trace("stop", size);
      stopped = true;
      if (done) return;
      clearTimeout(bufferTimer);
      if (!selection || !entry.current() || !size || workerTask) {
        finish(null);
        return;
      }
      const body = new Uint8Array(size);
      let offset = 0;
      for (const chunk of chunks) {
        body.set(new Uint8Array(chunk), offset);
        offset += chunk.byteLength;
      }
      if (!transform(body.buffer, selection.html, selection.replace,
        output => finish(entry.current() ? output : null))) finish(null);
    };
    stream.onerror = () => {
      if (!done) console.warn("Midori response stream failed", stream.error);
      if (release()) chunks.length = 0;
    };
  }

  function track(details, decision, current) {
    const id = details.requestId;
    if (!id || !responseTypes.has(details.type) || !/^https?:/.test(details.url) ||
        decision.redirectUrl || decision.cancel || (!decision.csp && !decision.response)) return;
    if (entries.size >= 2048) return;
    if (details.type !== "main_frame" && details.type !== "sub_frame") {
      let host = new URL(details.url).hostname;
      while (host && !replacementHosts.has(host)) host = host.includes(".") ? host.slice(host.indexOf(".") + 1) : "";
      if (!host) return;
    }
    const trace = (...args) => {
      if (details.url.startsWith("http://127.0.0.1:")) console.warn("Midori response probe", details.type, id, ...args);
    };
    const canFilter = details.method === "GET" && (decision.response?.html?.length || decision.response?.replace?.length);
    trace("tracked", details.method, JSON.stringify(decision.response));
    const entry = { decision, current, trace, tabId: details.tabId, canFilter, headersPending: true, body: null };
    entries.set(id, entry);
    if (canFilter && details.type === "script") {
      attach(id, entry);
    }
  }

  function selectBody(details, headers, response) {
    if (!response || details.statusCode < 200 || details.statusCode >= 300 ||
        details.statusCode === 204 || details.statusCode === 205 || details.statusCode === 206 ||
        headers.has("content-range") || /^(?:\s*)attachment(?:\s*;|\s*$)/i.test(headers.get("content-disposition") || "") ||
        Number(headers.get("content-length")) > maxBytes) return null;
    const contentType = headers.get("content-type") || "";
    const mime = contentType.split(";", 1)[0].trim().toLowerCase();
    const charset = (/(?:^|;)\s*charset\s*=\s*"?([^";\s]+)/i.exec(contentType)?.[1] || "").toLowerCase();
    const utf8 = charset === "utf-8" || charset === "utf8";
    if (charset && !utf8) return null;
    const document = details.type === "main_frame" || details.type === "sub_frame";
    const html = document && mime === "text/html" && utf8 ? response.html : null;
    const text = mime.startsWith("text/") || mime === "application/javascript" ||
      mime === "application/json" || mime.endsWith("+json");
    const replace = text && (utf8 || !document) ? response.replace : null;
    return html?.length || replace?.length ? { html, replace } : null;
  }

  function receiveHeaders(details) {
    const entry = entries.get(details.requestId);
    if (!entry?.headersPending) return {};
    entry.headersPending = false;
    if (!entry.current()) {
      forget(details.requestId);
      return {};
    }
    const { csp, response } = entry.decision;
    const original = details.responseHeaders || [];
    const headers = new Map(original.map(header => [header.name.toLowerCase(), header.value]));
    const selection = entry.canFilter && selectBody(details, headers, response);
    entry.trace("headers", details.statusCode, headers.get("content-type"), headers.get("content-length"), JSON.stringify(selection));
    if (selection && startWorker()) {
      if (entry.body) entry.body.select(selection);
      else if (details.type !== "script") attach(details.requestId, entry, selection);
    } else entry.body?.cancel();
    if (!entry.body) entries.delete(details.requestId);

    const names = new Set();
    if (details.statusCode >= 200 && details.statusCode < 300) {
      for (const name of response?.removeHeaders || []) if (headersAllowed.has(name) && headers.has(name)) names.add(name);
    }
    if (selection && entry.body && headers.has("content-length")) names.add("content-length");
    if (!names.size && !csp) return {};
    const responseHeaders = original.filter(header => !names.has(header.name.toLowerCase()));
    if (csp) responseHeaders.push({ name: "Content-Security-Policy", value: csp });
    return { responseHeaders };
  }

  function forget(id) {
    const entry = entries.get(id);
    entries.delete(id);
    entry?.body?.cancel();
  }

  function complete(id) {
    if (!entries.get(id)?.body) entries.delete(id);
  }

  function forgetTab(tabId) {
    for (const [id, entry] of entries) if (entry.tabId === tabId) forget(id);
  }

  function clear() {
    for (const id of entries.keys()) forget(id);
  }

  function updateHosts(hosts) {
    const event = browser.webRequest.onHeadersReceived;
    if (!event) return;
    const next = new Set((hosts || []).filter(host => typeof host === "string" && /^[a-z0-9.-]+$/.test(host)));
    if (next.size === replacementHosts.size && Array.from(next).every(host => replacementHosts.has(host))) return;
    if (replacementHosts.size) event.removeListener(receiveSubresourceHeaders);
    replacementHosts = next;
    if (replacementHosts.size) {
      const urls = Array.from(replacementHosts, host => /^\d+(?:\.\d+){3}$/.test(host) ? `*://${host}/*` : `*://*.${host}/*`);
      event.addListener(receiveSubresourceHeaders, { urls, types: ["script", "stylesheet", "xmlhttprequest"] },
        ["blocking", "responseHeaders"]);
    }
  }

  function receiveSubresourceHeaders(details) {
    return receiveHeaders(details);
  }

  return { track, receiveHeaders, complete, forget, forgetTab, clear, updateHosts };
})();
