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

/** A host model that answers from a fixed list of responses, one per model turn. */
export function scriptedResponses(...responses) {
  const queue = [...responses];
  return () => {
    if (queue.length === 0) throw new Error("scripted model has no response left");
    return queue.shift();
  };
}
