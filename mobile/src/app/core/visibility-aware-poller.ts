export interface PollScheduler {
  set(delayMs: number, callback: () => void): unknown;
  clear(handle: unknown): void;
}

const browserScheduler: PollScheduler = {
  set: (delayMs, callback) => setTimeout(callback, delayMs),
  clear: (handle) => clearTimeout(handle as ReturnType<typeof setTimeout>)
};

/** Serial polling that pauses while its view/app/network is unavailable. */
export class VisibilityAwarePoller {
  private timer: unknown = null;
  private started = false;
  private running = false;

  constructor(
    private readonly task: () => Promise<void> | void,
    private readonly intervalMs: number,
    private readonly canRun: () => boolean,
    private readonly scheduler: PollScheduler = browserScheduler
  ) {}

  start(immediate = true): void {
    if (this.started) return;
    this.started = true;
    this.schedule(immediate ? 0 : this.intervalMs);
  }

  stop(): void {
    this.started = false;
    if (this.timer !== null) {
      this.scheduler.clear(this.timer);
      this.timer = null;
    }
  }

  availabilityChanged(): void {
    if (!this.started || !this.canRun() || this.running) return;
    this.schedule(0);
  }

  private schedule(delayMs: number): void {
    if (!this.started) return;
    if (this.timer !== null) this.scheduler.clear(this.timer);
    this.timer = this.scheduler.set(Math.max(0, delayMs), () => {
      this.timer = null;
      void this.tick();
    });
  }

  private async tick(): Promise<void> {
    if (!this.started) return;
    if (!this.canRun()) {
      this.schedule(this.intervalMs);
      return;
    }
    if (this.running) return;
    this.running = true;
    try {
      await this.task();
    } finally {
      this.running = false;
      this.schedule(this.intervalMs);
    }
  }
}
