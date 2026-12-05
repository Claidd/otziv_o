// Test-only preload: moves this child process's wall clock to SHIFT_CLOCK_TO before any module loads.
const target = process.env.SHIFT_CLOCK_TO;
if (target) {
  const RealDate = Date;
  const offset = RealDate.parse(target) - RealDate.now();
  class ShiftedDate extends RealDate {
    constructor(...args) { if (args.length === 0) super(RealDate.now() + offset); else super(...args); }
    static now() { return RealDate.now() + offset; }
  }
  globalThis.Date = ShiftedDate;
}
