import { describe, expect, it } from 'vitest';
import type { ReplayRun } from '../api/types';
import {
  fmtRunTime,
  fmtSpan,
  fromLocalInput,
  isActive,
  periodProblem,
  replayOutcome,
  replayScope,
  skippedText,
  toLocalInput,
} from './replay';

const limits = { minMinutes: 15, maxHours: 72 };
const now = new Date('2026-12-02T12:00:00Z');
const minutesAgo = (m: number) => new Date(now.getTime() - m * 60_000);

const run = (patch: Partial<ReplayRun>): ReplayRun => ({
  id: 'r1',
  from: '2026-12-02T10:00:00Z',
  to: '2026-12-02T11:00:00Z',
  projectId: null,
  projectName: null,
  serviceId: null,
  serviceName: null,
  sensitivity: 'medium',
  status: 'done',
  cancelRequested: false,
  minutesDone: 60,
  minutesTotal: 60,
  progress: 1,
  summary: null,
  error: null,
  createdAt: '2026-12-02T11:30:00Z',
  startedAt: null,
  finishedAt: null,
  createdByName: null,
  ...patch,
});

describe('replay', () => {
  it('accepts a past period within the limits', () => {
    expect(periodProblem(minutesAgo(60), now, limits, now)).toBeNull();
    expect(periodProblem(minutesAgo(15), minutesAgo(0), limits, now)).toBeNull();
  });

  it('explains what is wrong with a period', () => {
    expect(periodProblem(null, now, limits, now)).toBe('Choose when the period starts and ends.');
    expect(periodProblem(minutesAgo(-5), minutesAgo(-60), limits, now)).toBe('The period must be in the past.');
    expect(periodProblem(minutesAgo(30), minutesAgo(40), limits, now)).toBe('The period must start before it ends.');
    expect(periodProblem(minutesAgo(10), now, limits, now)).toBe('Choose at least 15 minutes.');
    expect(periodProblem(minutesAgo(73 * 60), now, limits, now)).toBe('Choose at most 72 hours.');
  });

  it('counts a period ending in the future only up to now', () => {
    expect(periodProblem(minutesAgo(10), minutesAgo(-60), limits, now)).toBe('Choose at least 15 minutes.');
  });

  it('round-trips datetime-local values to the minute', () => {
    const date = new Date(2026, 11, 2, 9, 5, 42);
    expect(toLocalInput(date)).toBe('2026-12-02T09:05');
    expect(fromLocalInput('2026-12-02T09:05')?.getTime()).toBe(new Date(2026, 11, 2, 9, 5).getTime());
    expect(fromLocalInput('')).toBeNull();
    expect(fromLocalInput('not a date')).toBeNull();
  });

  it('writes spans and run times in words', () => {
    expect(fmtSpan(45)).toBe('45 min');
    expect(fmtSpan(60)).toBe('1 h');
    expect(fmtSpan(75)).toBe('1 h 15 min');
    expect(fmtSpan(1440)).toBe('1 day');
    expect(fmtSpan(3060)).toBe('2 days 3 h');
    expect(fmtRunTime(820)).toBe('0.8 s');
    expect(fmtRunTime(12_400)).toBe('12 s');
    expect(fmtRunTime(185_000)).toBe('3 min 5 s');
    expect(fmtRunTime(null)).toBe('');
  });

  it('names the scope', () => {
    expect(replayScope({ projectName: null, serviceName: null })).toBe('All applications');
    expect(replayScope({ projectName: 'Shop', serviceName: null })).toBe('All services of Shop');
    expect(replayScope({ projectName: 'Shop', serviceName: 'payment-service' })).toBe('payment-service');
  });

  it('sums up the outcome in one line', () => {
    expect(isActive(run({ status: 'running' }))).toBe(true);
    expect(isActive(run({ status: 'done' }))).toBe(false);
    expect(replayOutcome(run({ status: 'queued' }))).toBe('Waiting for another replay to finish.');
    expect(replayOutcome(run({ status: 'running', progress: 0.25, minutesDone: 15 }))).toBe('25% (15 of 60 minutes)');
    expect(replayOutcome(run({ status: 'running', cancelRequested: true }))).toBe('Stopping…');
    expect(replayOutcome(run({ status: 'failed', error: 'The ML service could not be reached.' }))).toBe(
      'The ML service could not be reached.',
    );
    const summary = {
      services: 7,
      minutes: 60,
      seriesEvaluated: 3660,
      seriesSkipped: 0,
      skipReasons: {},
      anomaliesFound: 24,
      incidentsFound: 2,
      evaluationMinutes: 5,
      historyMinutes: 180,
      durationMs: 6200,
    };
    expect(replayOutcome(run({ summary }))).toBe('2 incidents from 24 anomalies');
    expect(replayOutcome(run({ summary: { ...summary, incidentsFound: 1, anomaliesFound: 1 } }))).toBe(
      '1 incident from 1 anomaly',
    );
    expect(replayOutcome(run({ summary: { ...summary, incidentsFound: 0, anomaliesFound: 1 } }))).toBe(
      '1 anomaly, no incident',
    );
    expect(replayOutcome(run({ summary: { ...summary, incidentsFound: 0, anomaliesFound: 0 } }))).toBe(
      'Nothing unusual found.',
    );
  });

  it('lists why some series were not judged', () => {
    expect(skippedText({})).toBeNull();
    expect(skippedText({ 'insufficient history': 3, 'only N usable points': 1 })).toBe(
      '3 × insufficient history; 1 × only N usable points',
    );
  });
});
