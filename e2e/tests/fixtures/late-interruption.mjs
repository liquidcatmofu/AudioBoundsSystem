import {installInterrupts} from '../../lib/lifecycle.mjs';
const signals=installInterrupts();
// The operation completed, but interruption arrived before handler disposal.
process.exitCode=0;
process.emit(process.argv[2]);
signals.dispose();
