import { parseEDNString, toEDNString, toEDNStringFromSimpleObject, toKeyword } from 'edn-data'

export { toKeyword }

export function parseEdn (text) {
  return parseEDNString(text, { mapAs: 'object', keywordAs: 'string' })
}

export function stringifyEdn (value) {
  return toEDNStringFromSimpleObject(value, { keysAs: 'keyword' }) + '\n'
}

export function stringifyRaw (value) {
  return toEDNString(value) + '\n'
}
