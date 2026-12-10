import 'reflect-metadata';
import { applyTestEnv } from './test-env.js';

// Runs inside each test worker before any test file is imported.
applyTestEnv();
