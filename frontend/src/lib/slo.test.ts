import { describe, expect, it } from 'vitest';
import {
  budgetAsTime,
  burnAdvice,
  fmtBudget,
  fmtBurn,
  fmtExhaustion,
  fmtSli,
  fmtTarget,
  sloScope,
  sloStatusView,
} from './slo';

describe('SLO formatting', () => {
  it('shows targets and SLIs with the digits that matter', () => {
    expect(fmtTarget(99.9)).toBe('99.9%');
    expect(fmtTarget(99.95)).toBe('99.95%');
    expect(fmtTarget(95)).toBe('95%');
    expect(fmtSli(0.99962)).toBe('99.962%');
    expect(fmtSli(0.95)).toBe('95%');
    expect(fmtSli(null)).toBe('—');
  });

  it('never rounds an imperfect SLI up to 100%', () => {
    expect(fmtSli(0.9999999)).toBe('99.999%');
    expect(fmtSli(1)).toBe('100%');
    // Floating-point products just under a whole number still read correctly.
    expect(fmtSli(0.9996)).toBe('99.96%');
    expect(fmtSli(1 - 1e-12)).toBe('99.999%');
  });

  it('shows budget left, and overspending in words', () => {
    expect(fmtBudget(0.623)).toBe('62%');
    expect(fmtBudget(0)).toBe('0%');
    expect(fmtBudget(0.29)).toBe('29%');
    expect(fmtBudget(0.57)).toBe('57%');
    expect(fmtBudget(-0.4)).toBe('Overspent by 40%');
    expect(fmtBudget(null)).toBe('—');
  });

  it('formats burn rates', () => {
    expect(fmtBurn(0)).toBe('0×');
    expect(fmtBurn(0.42)).toBe('0.4×');
    expect(fmtBurn(2)).toBe('2×');
    expect(fmtBurn(16.24)).toBe('16×');
    expect(fmtBurn(null)).toBe('—');
  });

  it('turns hours to exhaustion into words', () => {
    expect(fmtExhaustion(null)).toBeNull();
    expect(fmtExhaustion(0.3)).toBe('under an hour');
    expect(fmtExhaustion(30)).toBe('about 30 h');
    expect(fmtExhaustion(180)).toBe('about 8 days');
  });

  it('expresses the budget as full-outage time', () => {
    expect(budgetAsTime(99.9, 30)).toBe('43 min');
    expect(budgetAsTime(99.99, 30)).toBe('4.3 min');
    expect(budgetAsTime(99, 30)).toBe('7.2 h');
    expect(budgetAsTime(95, 30)).toBe('36 h');
    expect(budgetAsTime(90, 30)).toBe('3 days');
  });

  it('gives advice from the burn rates', () => {
    expect(burnAdvice(20, 3)).toMatch(/very fast/);
    expect(burnAdvice(2, 7)).toMatch(/fast/);
    expect(burnAdvice(1.5, 1.2)).toMatch(/little faster/);
    expect(burnAdvice(0.2, 0.3)).toBe('Within budget.');
    expect(burnAdvice(null, null)).toMatch(/No requests/);
  });

  it('names the scope and the status in words', () => {
    expect(sloScope('POST', '/api/checkout')).toBe('POST /api/checkout');
    expect(sloScope(null, null)).toBe('All endpoints');
    expect(sloStatusView.breached.label).toBe('Budget spent');
    expect(sloStatusView.at_risk.health).toBe('watch');
  });
});
