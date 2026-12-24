export class FakeEventSource {
  static instances = []
  static get latest() { return this.instances.at(-1) }

  constructor(url) {
    this.url = url
    this.listeners = {}
    this.onerror = null
    this.closed = false
    FakeEventSource.instances.push(this)
  }
  addEventListener(name, fn) { this.listeners[name] = fn }
  emit(name, data) { this.listeners[name]?.({ data: typeof data === 'string' ? data : JSON.stringify(data) }) }
  fail() { this.onerror?.() }
  close() { this.closed = true }
}
