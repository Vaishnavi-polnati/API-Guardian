// The API key lives in sessionStorage only: not localStorage, cookies, URLs or logs.
const KEY = 'apiguardian.apiKey'

export const keyStore = {
  get: (): string | null => sessionStorage.getItem(KEY),
  set: (key: string) => sessionStorage.setItem(KEY, key),
  clear: () => sessionStorage.removeItem(KEY),
}
