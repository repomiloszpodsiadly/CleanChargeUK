import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { OptimalWindowResponse } from '../../core/models/energy.model';
import { ChargingPlannerComponent } from './charging-planner.component';

describe('ChargingPlannerComponent', () => {
  let fixture: ComponentFixture<ChargingPlannerComponent>;
  let component: ChargingPlannerComponent;
  const availableWindow = (overrides: Partial<OptimalWindowResponse> = {}): OptimalWindowResponse => ({
    source: 'fixture', region: 'London', regionId: 13, asOf: '2030-01-01T10:00:00Z', hours: 2,
    status: 'AVAILABLE', start: '2030-01-01T12:15:00Z', end: '2030-01-01T14:15:00Z',
    averageCleanEnergyPercentage: 76.5, expectedSlots: 96, validSlots: 72,
    coveragePercentage: 75, coverageStatus: 'PARTIAL', freshness: 'STALE',
    generationProvenance: { fetchedAt: '2030-01-01T09:00:00Z', publishedAt: null },
    intensityProvenance: { fetchedAt: '2030-01-01T09:00:00Z', publishedAt: null },
    ...overrides,
  });

  beforeEach(async () => {
    await TestBed.configureTestingModule({ imports: [ChargingPlannerComponent], providers: [provideRouter([])] }).compileComponents();
    fixture = TestBed.createComponent(ChargingPlannerComponent);
    component = fixture.componentInstance;
    component.regionId = 13;
    component.regionName = 'London';
    component.hours = 2;
    component.now = Date.parse('2030-01-01T10:00:00Z');
  });

  it('offers a reload-safe handoff for a current available recommendation and labels partial/stale evidence', () => {
    component.state = { kind: 'ready', data: availableWindow() };
    fixture.detectChanges();
    expect(component.canBookWindow).toBe(true);
    const link = fixture.nativeElement.querySelector('.book-window-button') as HTMLAnchorElement;
    expect(link.textContent).toContain('Book this window');
    const params = new URL(link.href, 'http://localhost').searchParams;
    expect(params.get('handoff')).toBe('planner');
    expect(params.get('windowStatus')).toBe('AVAILABLE');
    expect(params.get('regionId')).toBe('13');
    expect(params.get('startAt')).toBe('2030-01-01T12:15:00.000Z');
    expect(params.get('durationHours')).toBe('2');
    expect(params.get('coverageStatus')).toBe('PARTIAL');
    expect(params.get('freshness')).toBe('STALE');
    expect(fixture.nativeElement.textContent).toContain('partial forecast coverage');
    expect(fixture.nativeElement.textContent).toContain('may be stale');
    expect(fixture.nativeElement.textContent).toContain('not a charger-specific forecast');
  });

  it('does not hand off no-window, expired, mismatched-region, or invalid-duration results', () => {
    const noWindow = { ...availableWindow(), status: 'NO_WINDOW' as const, start: null, end: null };
    component.state = { kind: 'ready', data: noWindow };
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.book-window-button')).toBeNull();

    component.state = { kind: 'ready', data: availableWindow() };
    component.now = Date.parse('2030-01-01T12:15:00Z');
    fixture.detectChanges();
    expect(component.canBookWindow).toBe(false);
    expect(fixture.nativeElement.querySelector('.book-window-button')).toBeNull();

    component.now = Date.parse('2030-01-01T11:00:00Z');
    component.state = { kind: 'ready', data: availableWindow({ regionId: 5 }) };
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.book-window-button')).toBeNull();

    component.state = { kind: 'ready', data: availableWindow({ end: '2030-01-01T15:15:00Z', hours: 7 }) };
    component.hours = 7;
    fixture.detectChanges();
    expect(component.canBookWindow).toBe(false);
    expect(fixture.nativeElement.querySelector('.book-window-button')).toBeNull();
  });

  it('omits region ID for a national recommendation and keeps the national scope explicit', () => {
    component.regionId = null;
    component.regionName = 'Great Britain · National';
    component.state = { kind: 'ready', data: availableWindow({ region: 'NATIONAL', regionId: null, coverageStatus: 'COMPLETE', freshness: 'FRESH' }) };
    fixture.detectChanges();
    expect(component.canBookWindow).toBe(true);
    const link = fixture.nativeElement.querySelector('.book-window-button') as HTMLAnchorElement;
    expect(new URL(link.href, 'http://localhost').searchParams.has('regionId')).toBe(false);
    expect(fixture.nativeElement.textContent).toContain('not a charger-specific forecast');
  });
});
