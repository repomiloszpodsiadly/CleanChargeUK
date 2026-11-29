import { Component, EventEmitter, Output } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { ActivatedRoute } from '@angular/router';
import { Observable, Subject, of, throwError } from 'rxjs';

import {
  DailyEnergyResponse,
  EnergyForecastResponse,
  EnergyRegion,
  OptimalWindowResponse,
} from '../../core/models/energy.model';
import { EnergyApiService } from '../../core/services/energy-api.service';
import { RegionalEnergyExperienceComponent } from '../explore/regional-energy-experience.component';
import { DashboardComponent } from './dashboard.component';

@Component({
  selector: 'app-regional-energy-experience',
  standalone: true,
  template: '',
})
class RegionalEnergyExperienceStub {
  @Output() regionSelected = new EventEmitter<number>();
  @Output() planInRegion = new EventEmitter<number>();
}

vi.mock('chart.js/auto', () => ({
  default: class {
    data: unknown;
    options: unknown;
    destroyed = false;
    updateCount = 0;
    constructor(_target: unknown, configuration: { data: unknown; options: unknown }) {
      this.data = configuration.data;
      this.options = configuration.options;
    }
    update(): void { this.updateCount += 1; }
    destroy(): void { this.destroyed = true; }
  },
}));

describe('DashboardComponent', () => {
  const regions: EnergyRegion[] = [
    { id: 13, name: 'London' },
    { id: 5, name: 'Yorkshire' },
  ];

  const partialDaily = (source = 'fixture'): DailyEnergyResponse => ({
    source,
    asOf: '2025-01-01T12:00:00Z',
    regionId: null,
    currentStatus: 'COMPLETE',
    currentMix: [
      { fuel: 'wind', percentage: 0 },
      { fuel: 'gas', percentage: 100 },
    ],
    currentCleanEnergyPercentage: 0,
    freshness: 'FRESH',
    generationProvenance: { fetchedAt: '2025-01-01T11:59:00Z', publishedAt: null },
    intensityProvenance: { fetchedAt: '2025-01-01T11:58:00Z', publishedAt: null },
    days: [
      {
        date: '2025-01-01', expectedSlots: 48, validSlots: 24, coveragePercentage: 50,
        status: 'PARTIAL', cleanEnergyPercentage: 0,
        mix: [{ fuel: 'wind', percentage: 0 }, { fuel: 'gas', percentage: 100 }],
      },
      {
        date: '2025-01-02', expectedSlots: 48, validSlots: 0, coveragePercentage: 0,
        status: 'UNAVAILABLE', cleanEnergyPercentage: null, mix: [],
      },
      {
        date: '2025-01-03', expectedSlots: 48, validSlots: 12, coveragePercentage: 25,
        status: 'PARTIAL', cleanEnergyPercentage: 35,
        mix: [{ fuel: 'wind', percentage: 35 }, { fuel: 'gas', percentage: 65 }],
      },
    ],
  });

  const availablePlanner = (hours = 3): OptimalWindowResponse => ({
    source: 'fixture', region: 'NATIONAL', regionId: null, asOf: '2030-01-01T12:00:00Z', hours,
    status: 'AVAILABLE', start: '2030-01-01T13:00:00Z', end: '2030-01-01T16:00:00Z',
    averageCleanEnergyPercentage: 72.5,
    expectedSlots: 96, validSlots: 12, coveragePercentage: 12 * 100 / 96, coverageStatus: 'PARTIAL',
    freshness: 'FRESH',
    generationProvenance: { fetchedAt: '2030-01-01T11:59:00Z', publishedAt: null },
    intensityProvenance: { fetchedAt: '2030-01-01T11:58:00Z', publishedAt: null },
  });

  const forecastResponse = (source = 'fixture'): EnergyForecastResponse => ({
    regionId: null,
    source,
    asOf: '2030-01-01T12:00:00Z',
    from: '2030-01-01T12:00:00Z',
    to: '2030-01-03T12:00:00Z',
    intervalMinutes: 30,
    generation: {
      expectedSlots: 96, validSlots: 95, coveragePercentage: 95 * 100 / 96,
      status: 'PARTIAL', fetchedAt: '2030-01-01T11:59:00Z', publishedAt: null, freshness: 'FRESH',
    },
    intensity: {
      expectedSlots: 96, validSlots: 94, coveragePercentage: 94 * 100 / 96,
      status: 'PARTIAL', fetchedAt: '2030-01-01T11:58:00Z', publishedAt: null, freshness: 'FRESH',
    },
    slots: Array.from({ length: 96 }, (_, index) => ({
      from: new Date(Date.parse('2030-01-01T12:00:00Z') + index * 30 * 60 * 1000).toISOString(),
      to: new Date(Date.parse('2030-01-01T12:30:00Z') + index * 30 * 60 * 1000).toISOString(),
      cleanEnergyPercentage: index === 1 ? null : index === 0 ? 0 : 55,
      carbonIntensity: index === 1 || index === 2
        ? null
        : { forecast: index === 0 ? 0 : 120 + index, actual: null, unit: 'gCO2/kWh' },
    })),
  });

  const apiMock = {
    getRegions: vi.fn<() => Observable<EnergyRegion[]>>(),
    getDaily: vi.fn<(regionId: number | null) => Observable<DailyEnergyResponse>>(),
    getForecast: vi.fn<(regionId: number | null) => Observable<EnergyForecastResponse>>(),
    getOptimalWindow: vi.fn<(hours: number, regionId: number | null) => Observable<OptimalWindowResponse>>(),
  };

  let fixture: ComponentFixture<DashboardComponent>;
  let component: DashboardComponent;
  let fixtureDestroyed = false;
  let queryRegionId: string | null = null;

  beforeEach(async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2030-01-01T12:00:00Z'));
    fixtureDestroyed = false;
    vi.resetAllMocks();
    queryRegionId = null;
    apiMock.getRegions.mockReturnValue(of(regions));
    apiMock.getDaily.mockReturnValue(of(partialDaily()));
    apiMock.getForecast.mockReturnValue(of(forecastResponse()));
    apiMock.getOptimalWindow.mockImplementation((hours) => of(availablePlanner(hours)));

    await TestBed.configureTestingModule({
      imports: [DashboardComponent],
      providers: [
        { provide: EnergyApiService, useValue: apiMock },
        { provide: ActivatedRoute, useValue: { snapshot: { queryParamMap: { get: () => queryRegionId } } } },
      ],
    }).overrideComponent(DashboardComponent, {
      remove: { imports: [RegionalEnergyExperienceComponent] },
      add: { imports: [RegionalEnergyExperienceStub] },
    }).compileComponents();

    fixture = TestBed.createComponent(DashboardComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  afterEach(() => {
    if (!fixtureDestroyed) fixture.destroy();
    vi.useRealTimers();
  });

  it('loads national data by default and shows the three actual London dates', () => {
    expect(apiMock.getDaily).toHaveBeenCalledWith(null);
    expect(apiMock.getForecast).toHaveBeenCalledWith(null);
    expect(apiMock.getOptimalWindow).toHaveBeenCalledWith(3, null);
    expect(component.selectedRegionName).toBe('Great Britain · National');
    expect(component.dailyState.kind).toBe('partial');
    expect(component.forecastState.kind).toBe('partial');
    expect(component.forecastData?.slots).toHaveLength(96);
    expect(component.displayDates).toEqual(['2025-01-01', '2025-01-02', '2025-01-03']);
    expect(fixture.nativeElement.textContent).not.toContain('incomplete provider coverage');
    expect(fixture.nativeElement.textContent).not.toContain('Comparison is limited by incomplete coverage');
    expect(fixture.nativeElement.textContent).toContain('Partial');
    expect(fixture.nativeElement.textContent).toContain('12 / 48 slots');
    expect(fixture.nativeElement.textContent).toContain('Forecast coverage');
    expect(fixture.nativeElement.textContent).toContain('Best window among the available forecast data');
  });

  it('places the regional map first without a redundant snapshot or region selector', () => {
    const overview = fixture.nativeElement.querySelector('.overview') as HTMLElement;
    const map = overview.children.item(0);

    expect(map?.tagName.toLowerCase()).toBe('app-regional-energy-experience');
    expect(overview.querySelector('.overview__eyebrow')).toBeNull();
    expect(overview.querySelector('.overview__planner-link')).toBeNull();
    expect(overview.querySelector('.current-card')).toBeNull();
    expect(overview.querySelector('#energy-region')).toBeNull();
    expect(overview.querySelector('.daily-section')).not.toBeNull();
  });

  it('applies a valid planner region handoff and safely ignores an unsupported query ID', () => {
    fixtureDestroyed = true;
    fixture.destroy();
    queryRegionId = '13';
    fixture = TestBed.createComponent(DashboardComponent);
    component = fixture.componentInstance;
    fixtureDestroyed = false;
    fixture.detectChanges();
    expect(apiMock.getDaily).toHaveBeenLastCalledWith(13);
    expect(apiMock.getForecast).toHaveBeenLastCalledWith(13);
    expect(apiMock.getOptimalWindow).toHaveBeenLastCalledWith(3, 13);

    fixtureDestroyed = true;
    fixture.destroy();
    queryRegionId = '99';
    fixture = TestBed.createComponent(DashboardComponent);
    component = fixture.componentInstance;
    fixtureDestroyed = false;
    fixture.detectChanges();
    expect(apiMock.getDaily).toHaveBeenLastCalledWith(null);
    expect(apiMock.getOptimalWindow).toHaveBeenLastCalledWith(3, null);
  });

  it('focuses the existing planner after a valid Explore route handoff renders', async () => {
    const scrollIntoView = vi.fn();
    const focus = vi.spyOn(HTMLElement.prototype, 'focus');
    const scrollDescriptor = Object.getOwnPropertyDescriptor(HTMLElement.prototype, 'scrollIntoView');
    Object.defineProperty(HTMLElement.prototype, 'scrollIntoView', {
      configurable: true,
      value: scrollIntoView,
    });
    try {
      queryRegionId = '6';
      fixtureDestroyed = true;
      fixture.destroy();
      fixture = TestBed.createComponent(DashboardComponent);
      component = fixture.componentInstance;
      fixtureDestroyed = false;
      fixture.detectChanges();

      await fixture.whenStable();
      const planner = fixture.nativeElement.querySelector('#planner-panel') as HTMLElement;
      expect(component.selectedRegionId).toBe(6);
      expect(scrollIntoView.mock.contexts).toContain(planner);
      expect(focus.mock.contexts).toContain(planner);
      expect(focus).toHaveBeenCalledWith({ preventScroll: true });
      expect(apiMock.getOptimalWindow).toHaveBeenLastCalledWith(3, 6);
    } finally {
      if (scrollDescriptor) {
        Object.defineProperty(HTMLElement.prototype, 'scrollIntoView', scrollDescriptor);
      } else {
        delete (HTMLElement.prototype as Partial<HTMLElement>).scrollIntoView;
      }
    }
  });

  it('keeps a valid zero distinct from an unavailable day and never substitutes the current mix', () => {
    const cards = fixture.nativeElement.querySelectorAll('app-energy-day-card');
    expect(cards).toHaveLength(3);
    expect(cards[0].querySelector('.day-card__eyebrow')?.textContent).toContain('Great Britain · National');
    expect(cards[0].textContent).toContain('0%');
    expect(cards[0].textContent).toContain('Wind');
    expect(cards[1].textContent).toContain('No valid generation data for this date');
    expect(cards[1].textContent).not.toContain('Wind');
  });

  it('cancels out-of-order A to B to A responses and retains only the last selection', () => {
    const firstA = new Subject<DailyEnergyResponse>();
    const responseB = new Subject<DailyEnergyResponse>();
    const lastA = new Subject<DailyEnergyResponse>();
    let londonCalls = 0;
    apiMock.getDaily.mockImplementation((regionId) => {
      if (regionId === 13) return ++londonCalls === 1 ? firstA : lastA;
      if (regionId === 5) return responseB;
      return of(partialDaily());
    });

    component.selectRegion(13);
    component.selectRegion(5);
    component.selectRegion(13);
    responseB.next(partialDaily('stale-B'));
    firstA.next(partialDaily('stale-A'));

    expect(component.dailyState.kind).toBe('connecting');
    lastA.next(partialDaily('latest-A'));
    fixture.detectChanges();
    expect(component.dailyState.kind).toBe('partial');
    expect(component.dailyData?.source).toBe('latest-A');
    expect(component.selectedRegionId).toBe(13);
    expect(fixture.nativeElement.querySelector('.day-card__eyebrow')?.textContent).toContain('London');
  });

  it('recovers after an error and explicit retry repeats the same selection', () => {
    const plannerCalls = apiMock.getOptimalWindow.mock.calls.length;
    apiMock.getDaily.mockReturnValueOnce(throwError(() => new Error('provider down')));
    component.retryDaily();
    expect(component.dailyState.kind).toBe('error');

    apiMock.getDaily.mockReturnValueOnce(of(partialDaily('recovered')));
    component.retryDaily();

    expect(apiMock.getDaily).toHaveBeenLastCalledWith(null);
    expect(component.dailyData?.source).toBe('recovered');
    expect(component.dailyState.kind).toBe('partial');
    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(plannerCalls);
  });

  it('offers manual refresh for successful daily data and calls only the daily endpoint', () => {
    component.selectRegion(13);
    const dailyCalls = apiMock.getDaily.mock.calls.length;
    const plannerCalls = apiMock.getOptimalWindow.mock.calls.length;
    const refreshButton = fixture.nativeElement.querySelector('.section-heading__actions button') as HTMLButtonElement;
    refreshButton.click();

    expect(apiMock.getDaily).toHaveBeenCalledTimes(dailyCalls + 1);
    expect(apiMock.getDaily).toHaveBeenLastCalledWith(13);
    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(plannerCalls);
  });

  it('refreshes only the selected forecast timeline when the forecast refresh is activated', () => {
    component.selectRegion(13);
    const forecastCalls = apiMock.getForecast.mock.calls.length;
    const dailyCalls = apiMock.getDaily.mock.calls.length;
    const plannerCalls = apiMock.getOptimalWindow.mock.calls.length;

    component.retryForecast();

    expect(apiMock.getForecast).toHaveBeenCalledTimes(forecastCalls + 1);
    expect(apiMock.getForecast).toHaveBeenLastCalledWith(13);
    expect(apiMock.getDaily).toHaveBeenCalledTimes(dailyCalls);
    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(plannerCalls);
  });

  it('cancels obsolete forecast requests after rapid region changes', () => {
    const firstA = new Subject<EnergyForecastResponse>();
    const responseB = new Subject<EnergyForecastResponse>();
    const lastA = new Subject<EnergyForecastResponse>();
    let londonCalls = 0;
    apiMock.getForecast.mockImplementation((regionId) => {
      if (regionId === 13) return ++londonCalls === 1 ? firstA : lastA;
      if (regionId === 5) return responseB;
      return of(forecastResponse());
    });

    component.selectRegion(13);
    component.selectRegion(5);
    component.selectRegion(13);
    responseB.next(forecastResponse('stale-B'));
    firstA.next(forecastResponse('stale-A'));
    expect(component.forecastState.kind).toBe('connecting');

    lastA.next(forecastResponse('latest-A'));
    expect(component.forecastState.kind).toBe('partial');
    expect(component.forecastData?.source).toBe('latest-A');
  });

  it('requests the exact selected duration and renders NO_WINDOW without a nearby substitute', () => {
    apiMock.getOptimalWindow.mockImplementation((hours) => of({
      ...availablePlanner(hours), status: 'NO_WINDOW', start: null, end: null,
      averageCleanEnergyPercentage: null,
    }));

    const duration = fixture.nativeElement.querySelector('#duration-range') as HTMLInputElement;
    duration.value = '5';
    duration.dispatchEvent(new Event('input'));
    expect(component.plannerState.kind).toBe('connecting');
    vi.advanceTimersByTime(200);
    fixture.detectChanges();

    expect(apiMock.getOptimalWindow).toHaveBeenLastCalledWith(5, null);
    expect(fixture.nativeElement.textContent).toContain('No supported 5-hour window was found in the available forecast data');
    expect(fixture.nativeElement.textContent).not.toContain('Window for 6 hours');
  });

  it('uses London date boundaries and formats timestamps in London time', () => {
    const summer = partialDaily();
    summer.asOf = '2025-07-01T23:30:00Z';
    apiMock.getDaily.mockReturnValue(of(summer));
    component.retryDaily();

    expect(component.displayDates).toEqual(['2025-07-02', '2025-07-03', '2025-07-04']);
    expect(component.formatLondonInstant('2025-01-01T13:00:00Z')).toContain('13:00');
  });

  it('relabels daily snapshot dates at London midnight', () => {
    vi.setSystemTime(new Date('2030-01-01T23:45:00Z'));
    const snapshot = partialDaily();
    snapshot.asOf = '2030-01-01T23:30:00Z';
    apiMock.getDaily.mockReturnValue(of(snapshot));
    component.retryDaily();
    fixture.detectChanges();

    expect(component.dailySnapshotIsForToday).toBe(true);
    expect(fixture.nativeElement.textContent).toContain('Today and the next two days');

    vi.advanceTimersByTime(15 * 60 * 1000);
    fixture.detectChanges();

    expect(component.now).toBe(Date.parse('2030-01-02T00:00:00Z'));
    expect(component.dailySnapshotIsStale).toBe(true);
    expect(fixture.nativeElement.textContent).toContain('Snapshot dates from 2030-01-01');
    expect(fixture.nativeElement.textContent).toContain("do not represent today's forecast");
  });

  it('marks an AVAILABLE response stale immediately when it arrives after its start', () => {
    apiMock.getOptimalWindow.mockReturnValue(of({
      ...availablePlanner(),
      asOf: '2030-01-01T11:00:00Z',
      start: '2030-01-01T11:30:00Z',
      end: '2030-01-01T14:30:00Z',
    }));
    component.retryPlanner();
    fixture.detectChanges();

    expect(component.plannerState.kind).toBe('ready');
    expect(fixture.nativeElement.textContent).toContain('This recommendation has expired');
    expect(fixture.nativeElement.textContent).not.toContain('Average clean generation');
  });

  it('does not treat invalid recommendation timestamps as fresh', () => {
    apiMock.getOptimalWindow.mockReturnValue(of({
      ...availablePlanner(),
      asOf: 'not-an-instant',
      start: '2030-01-01T13:00:00Z',
    }));
    component.retryPlanner();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('This recommendation has expired');
    expect(fixture.nativeElement.textContent).not.toContain('Average clean generation');
  });

  it('expires NO_WINDOW at the snapshot half-hour boundary and refreshes only the planner', () => {
    vi.setSystemTime(new Date('2030-01-01T10:15:00Z'));
    apiMock.getOptimalWindow.mockReturnValue(of({
      ...availablePlanner(),
      asOf: '2030-01-01T10:00:00Z',
      status: 'NO_WINDOW',
      start: null,
      end: null,
      averageCleanEnergyPercentage: null,
      coverageStatus: 'COMPLETE',
    }));
    component.retryPlanner();
    fixture.detectChanges();

    expect(component.plannerState.kind).toBe('ready');
    expect(fixture.nativeElement.textContent).toContain('No complete 3-hour window was found');
    expect(fixture.nativeElement.textContent).toContain('Refresh planner');
    const dailyCalls = apiMock.getDaily.mock.calls.length;
    const plannerCalls = apiMock.getOptimalWindow.mock.calls.length;

    vi.advanceTimersByTime(15 * 60 * 1000);
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('This no-window result is based on an expired snapshot');
    const refreshButton = Array.from(
      fixture.nativeElement.querySelectorAll('button') as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.trim() === 'Refresh planner') as HTMLButtonElement;
    refreshButton.click();

    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(plannerCalls + 1);
    expect(apiMock.getOptimalWindow).toHaveBeenLastCalledWith(3, null);
    expect(apiMock.getDaily).toHaveBeenCalledTimes(dailyCalls);
  });

  it('lets a successful planner result refresh only its endpoint with the selected inputs', () => {
    component.selectRegion(13);
    component.onHoursChange(5);
    vi.advanceTimersByTime(200);
    const dailyCalls = apiMock.getDaily.mock.calls.length;
    const plannerCalls = apiMock.getOptimalWindow.mock.calls.length;
    fixture.detectChanges();

    const refreshButton = Array.from(
      fixture.nativeElement.querySelectorAll('.planner-result__actions button') as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.trim() === 'Refresh planner') as HTMLButtonElement;
    refreshButton.click();

    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(plannerCalls + 1);
    expect(apiMock.getOptimalWindow).toHaveBeenLastCalledWith(5, 13);
    expect(apiMock.getDaily).toHaveBeenCalledTimes(dailyCalls);
  });

  it('keeps the regional map as the only region-selection entry point on Overview', () => {
    expect(fixture.nativeElement.querySelector('#energy-region')).toBeNull();
    expect(fixture.nativeElement.querySelector('app-regional-energy-experience')).not.toBeNull();
    component.onHoursChange(5);
    vi.advanceTimersByTime(200);
    const map = fixture.debugElement.query(By.directive(RegionalEnergyExperienceStub)).componentInstance as RegionalEnergyExperienceStub;
    map.regionSelected.emit(13);
    expect(apiMock.getDaily).toHaveBeenLastCalledWith(13);
    expect(apiMock.getForecast).toHaveBeenLastCalledWith(13);
    expect(apiMock.getOptimalWindow).toHaveBeenLastCalledWith(5, 13);
  });

  it('debounces rapid slider movement to one request for the final duration', () => {
    const callsBefore = apiMock.getOptimalWindow.mock.calls.length;
    const duration = fixture.nativeElement.querySelector('#duration-range') as HTMLInputElement;
    for (const value of ['4', '5', '6']) {
      duration.value = value;
      duration.dispatchEvent(new Event('input'));
    }

    expect(component.plannerState.kind).toBe('connecting');
    vi.advanceTimersByTime(200);

    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(callsBefore + 1);
    expect(apiMock.getOptimalWindow).toHaveBeenLastCalledWith(6, null);
  });

  it('cancels delayed planner responses so an older duration cannot replace the latest result', () => {
    const staleResponse = new Subject<OptimalWindowResponse>();
    const latestResponse = new Subject<OptimalWindowResponse>();
    apiMock.getOptimalWindow
      .mockReturnValueOnce(staleResponse)
      .mockReturnValueOnce(latestResponse);

    component.onHoursChange(4);
    vi.advanceTimersByTime(200);
    expect(apiMock.getOptimalWindow).toHaveBeenLastCalledWith(4, null);

    component.onHoursChange(5);
    vi.advanceTimersByTime(200);
    staleResponse.next(availablePlanner(4));
    expect(component.plannerState.kind).toBe('connecting');

    latestResponse.next(availablePlanner(5));
    expect(component.plannerState.kind).toBe('ready');
    expect(component.plannerState.kind === 'ready' && component.plannerState.data.hours).toBe(5);
  });

  it('cancels a pending slider request when region changes and uses both latest values', () => {
    const callsBefore = apiMock.getOptimalWindow.mock.calls.length;
    component.onHoursChange(5);
    component.selectRegion(13);

    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(callsBefore + 1);
    expect(apiMock.getOptimalWindow).toHaveBeenLastCalledWith(5, 13);
    vi.advanceTimersByTime(200);
    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(callsBefore + 1);
  });

  it('retries the unchanged selected region and duration immediately', () => {
    component.selectRegion(13);
    component.onHoursChange(5);
    const callsBeforeRetry = apiMock.getOptimalWindow.mock.calls.length;

    component.retryPlanner();

    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(callsBeforeRetry + 1);
    expect(apiMock.getOptimalWindow).toHaveBeenLastCalledWith(5, 13);
    vi.advanceTimersByTime(200);
    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(callsBeforeRetry + 1);
  });

  it('hides a recommendation at its start, updates on clock ticks, and never polls', () => {
    expect(fixture.nativeElement.textContent).toContain('Average clean generation');
    const dailyCalls = apiMock.getDaily.mock.calls.length;
    const plannerCalls = apiMock.getOptimalWindow.mock.calls.length;

    vi.advanceTimersByTime(60 * 60 * 1000);
    fixture.detectChanges();

    expect(component.now).toBe(Date.parse('2030-01-01T13:00:00.000Z'));
    expect(fixture.nativeElement.textContent).toContain('This recommendation has expired');
    expect(fixture.nativeElement.textContent).not.toContain('Average clean generation');
    expect(fixture.nativeElement.querySelector('.planner-result__error button')?.textContent).toContain('Refresh planner');
    expect(apiMock.getDaily).toHaveBeenCalledTimes(dailyCalls);
    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(plannerCalls);
  });

  it('refreshes its local clock when a background tab becomes visible and cleans up timers', () => {
    const clockBefore = component.now;
    const dailyCalls = apiMock.getDaily.mock.calls.length;
    const plannerCalls = apiMock.getOptimalWindow.mock.calls.length;
    vi.setSystemTime(new Date('2030-01-01T13:00:00Z'));
    document.dispatchEvent(new Event('visibilitychange'));
    fixture.detectChanges();
    expect(component.now).toBe(Date.now());
    expect(component.now).toBeGreaterThan(clockBefore);
    expect(apiMock.getDaily).toHaveBeenCalledTimes(dailyCalls);
    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(plannerCalls);

    const clockAtDestroy = component.now;
    fixture.destroy();
    fixtureDestroyed = true;
    vi.setSystemTime(new Date('2030-01-01T14:00:00Z'));
    vi.advanceTimersByTime(60_000);
    expect(component.now).toBe(clockAtDestroy);
    expect(apiMock.getDaily).toHaveBeenCalledTimes(dailyCalls);
    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(plannerCalls);
  });

  it('updates forecast age and expiry locally without polling the API', () => {
    const dailyCalls = apiMock.getDaily.mock.calls.length;
    const forecastCalls = apiMock.getForecast.mock.calls.length;
    const plannerCalls = apiMock.getOptimalWindow.mock.calls.length;

    vi.advanceTimersByTime(3 * 60 * 1000);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('A refresh is recommended');
    expect(fixture.nativeElement.textContent).toContain('Fetched 5 minutes ago');
    expect(fixture.nativeElement.textContent).toContain('Fresh at fetch');
    expect(apiMock.getDaily).toHaveBeenCalledTimes(dailyCalls);
    expect(apiMock.getForecast).toHaveBeenCalledTimes(forecastCalls);
    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(plannerCalls);

    vi.advanceTimersByTime(57 * 60 * 1000);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Historical forecast snapshot');
    expect(fixture.nativeElement.textContent).toContain('not the current grid');
    expect(fixture.nativeElement.textContent).toContain('This recommendation has expired');
    expect(apiMock.getDaily).toHaveBeenCalledTimes(dailyCalls);
    expect(apiMock.getForecast).toHaveBeenCalledTimes(forecastCalls);
    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(plannerCalls);
  });
});
