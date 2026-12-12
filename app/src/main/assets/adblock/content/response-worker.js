"use strict";

let parserLoaded = false;
const decoder = new TextDecoder("utf-8", { fatal: true, ignoreBOM: true });
const encoder = new TextEncoder();

function readSegment(directive, start, pattern) {
  let value = "";
  for (let index = start; index < directive.length; index++) {
    const char = directive[index];
    if (char === "/") return { value, next: index + 1 };
    if (char === "\\" && index + 1 < directive.length) {
      const escaped = directive[++index];
      value += !pattern && (escaped === "/" || escaped === "\\") ? escaped : "\\" + escaped;
    } else {
      value += char;
    }
  }
  throw new Error("Invalid replacement");
}

function replaceText(text, directive, limit) {
  const pattern = readSegment(directive, 1, true);
  const replacement = readSegment(directive, pattern.next, false);
  let regex;
  try { regex = new RegExp(pattern.value, directive.slice(replacement.next)); } catch { return text; }
  const substitutions = Array.from(replacement.value.matchAll(/\$(\$|&|`|'|\d\d?|<[^>]+>)/g));
  const parts = [];
  let length = 0;
  let end = 0;
  const append = part => {
    length += part.length;
    if (length > limit) throw new Error("Response exceeds the output limit");
    parts.push(part);
  };

  for (let match; (match = regex.exec(text));) {
    append(text.slice(end, match.index));
    let offset = 0;
    for (const token of substitutions) {
      append(replacement.value.slice(offset, token.index));
      offset = token.index + token[0].length;
      const key = token[1];
      if (key === "$") append("$");
      else if (key === "&") append(match[0]);
      else if (key === "`") append(text.slice(0, match.index));
      else if (key === "'") append(text.slice(match.index + match[0].length));
      else if (key.startsWith("<") && match.groups) append(match.groups[key.slice(1, -1)] || "");
      else if (+key > 0 && +key < match.length) append(match[+key] || "");
      else if (key.length === 2 && +key[0] > 0 && +key[0] < match.length) {
        append(match[+key[0]] || "");
        append(key[1]);
      } else append(token[0]);
    }
    append(replacement.value.slice(offset));
    end = match.index + match[0].length;
    if (!regex.global) break;
    if (!match[0]) {
      const wide = regex.unicode && text.codePointAt(regex.lastIndex) > 0xffff;
      regex.lastIndex += wide ? 2 : 1;
    }
    if (parts.length > 16_384) throw new Error("Too many replacements");
  }
  if (!parts.length) return text;
  append(text.slice(end));
  return parts.join("");
}

function scriptSelector(rule) {
  const match = /^script(?:([.#])([\w-]+)|\[src(?:([*^$]?=)(?:"([^"]+)"|'([^']+)'))?])?(?::has-text\((.+)\))?$/.exec(rule);
  if (!match) return null;
  const [, attribute, value, operator, doubleQuoted, singleQuoted, rawText] = match;
  const source = doubleQuoted ?? singleQuoted;
  const isSrc = rule.startsWith("script[src");
  const pattern = rawText && /^\/(.+)\/([imsu]*)$/.exec(rawText);
  let regex;
  try { if (pattern) regex = new RegExp(pattern[1], pattern[2]); } catch { return null; }
  const text = rawText?.replace(/^(["'])(.*)\1$/, "$2");
  return node => {
    if (attribute === "#" && node.attrs.find(item => item.name === "id")?.value !== value) return false;
    if (attribute === "." && !node.attrs.find(item => item.name === "class")?.value.split(/[\t\n\f\r ]+/).includes(value)) return false;
    if (isSrc) {
      const src = node.attrs.find(item => item.name === "src")?.value;
      if (src === undefined || (operator === "=" && src !== source) ||
          (operator === "*=" && !src.includes(source)) || (operator === "^=" && !src.startsWith(source)) ||
          (operator === "$=" && !src.endsWith(source))) return false;
    }
    if (!text) return true;
    const content = node.childNodes.map(child => child.value || "").join("");
    return regex ? regex.test(content) : content.includes(text);
  };
}

function removeScripts(text, rules) {
  const selectors = rules.map(scriptSelector).filter(Boolean);
  if (!selectors.length || !/<script[\s/>]/i.test(text)) return text;
  loadParser();
  const document = MidoriHtmlParser.parse(text, { sourceCodeLocationInfo: true, scriptingEnabled: true });
  const ranges = [];
  const nodes = [document];
  while (nodes.length) {
    const node = nodes.pop();
    const location = node.sourceCodeLocation;
    if (node.tagName === "script" && node.namespaceURI === "http://www.w3.org/1999/xhtml" &&
        location?.startTag && location.endTag && selectors.some(matches => matches(node))) {
      ranges.push([location.startTag.startOffset, location.endTag.endOffset]);
    }
    for (const child of node.childNodes || []) nodes.push(child);
  }
  if (!ranges.length) return text;
  let end = 0;
  const result = [];
  for (const [start, stop] of ranges.sort(([a], [b]) => a - b)) {
    result.push(text.slice(end, start));
    end = stop;
  }
  result.push(text.slice(end));
  return result.join("");
}

function loadParser() {
  if (parserLoaded) return;
  importScripts("vendor/parse5.js");
  parserLoaded = true;
}

self.onmessage = ({ data: { body, html, replace, maxBytes, prepareHtml } }) => {
  if (prepareHtml) {
    loadParser();
    self.postMessage("html-ready");
    return;
  }
  try {
    const original = decoder.decode(body);
    let text = original;
    for (const rule of replace || []) text = replaceText(text, rule, maxBytes);
    if (html) text = removeScripts(text, html);
    if (text !== original) {
      const output = encoder.encode(text);
      if (output.byteLength <= maxBytes) {
        self.postMessage(output.buffer, [output.buffer]);
        return;
      }
    }
  } catch {}
  self.postMessage(null);
};
self.postMessage("ready");
