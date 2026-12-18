/** Small helpers shared by the TypeScript examples. */

/** Compact JSON with sorted keys and whole numbers without a fraction: the same text every language prints. */
export function canonical(value) {
  const normalize = (item) => {
    if (Array.isArray(item)) return item.map(normalize);
    if (item && typeof item === "object") {
      return Object.fromEntries(Object.keys(item).sort().map((key) => [key, normalize(item[key])]));
    }
    return item;
  };
  return JSON.stringify(normalize(value));
}

/**
 * The next scripted model reply; running out of replies is an error, as in every other language.
 * @template T
 * @param {T[]} replies
 * @returns {T}
 */
export function nextReply(replies) {
  const reply = replies.shift();
  if (reply === undefined) throw new Error("scripted model has no response left");
  return reply;
}
