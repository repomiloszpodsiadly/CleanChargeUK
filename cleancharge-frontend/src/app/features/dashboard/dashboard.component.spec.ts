import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Observable, Subject, of, throwError } from 'rxjs';

import { DailyEnergyResponse, EnergyRegion, OptimalWindowResponse } from '../../core/models/energy.model';
import { EnergyApiService } from '../../core/services/energy-api.service';
import { DashboardComponent } from './dashboard.component';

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
  });

  const apiMock = {
    getRegions: vi.fn<() => Observable<EnergyRegion[]>>(),
    getDaily: vi.fn<(regionId: number | null) => Observable<DailyEnergyResponse>>(),
    getOptimalWindow: vi.fn<(hours: number, regionId: number | null) => Observable<OptimalWindowResponse>>(),
  };

  let fixture: ComponentFixture<DashboardComponent>;
  let component: DashboardComponent;
  let fixtureDestroyed = false;

  beforeEach(async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2030-01-01T12:00:00Z'));
    fixtureDestroyed = false;
    vi.resetAllMocks();
    apiMock.getRegions.mockReturnValue(of(regions));
    apiMock.getDaily.mockReturnValue(of(partialDaily()));
    apiMock.getOptimalWindow.mockImplementation((hours) => of(availablePlanner(hours)));

    await TestBed.configureTestingModule({
      imports: [DashboardComponent],
      providers: [{ provide: EnergyApiService, useValue: apiMock }],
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
    expect(apiMock.getOptimalWindow).toHaveBeenCalledWith(3, null);
    expect(component.selectedRegionName).toBe('Great Britain · National');
    expect(component.dailyState.kind).toBe('partial');
    expect(component.displayDates).toEqual(['2025-01-01', '2025-01-02', '2025-01-03']);
    expect(fixture.nativeElement.textContent).toContain('Comparison is limited by incomplete coverage');
  });

  it('keeps a valid zero distinct from an unavailable day and never substitutes the current mix', () => {
    const cards = fixture.nativeElement.querySelectorAll('app-energy-day-card');
    expect(cards).toHaveLength(3);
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
    expect(component.dailyState.kind).toBe('partial');
    expect(component.dailyData?.source).toBe('latest-A');
    expect(component.selectedRegionId).toBe(13);
  });

  it('recovers after an error and explicit retry repeats the same selection', () => {
    apiMock.getDaily.mockReturnValueOnce(throwError(() => new Error('provider down')));
    component.retryDaily();
    expect(component.dailyState.kind).toBe('error');

    apiMock.getDaily.mockReturnValueOnce(of(partialDaily('recovered')));
    component.retryDaily();

    expect(apiMock.getDaily).toHaveBeenLastCalledWith(null);
    expect(component.dailyData?.source).toBe('recovered');
    expect(component.dailyState.kind).toBe('partial');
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
    expect(fixture.nativeElement.textContent).toContain('No complete 5-hour window is available');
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

  it('uses the accessible native selector to request a catalog region', () => {
    const select = fixture.nativeElement.querySelector('#energy-region') as HTMLSelectElement;
    select.value = '13';
    select.dispatchEvent(new Event('change'));

    expect(apiMock.getDaily).toHaveBeenLastCalledWith(13);
    expect(apiMock.getOptimalWindow).toHaveBeenLastCalledWith(3, 13);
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
    expect(fixture.nativeElement.querySelector('button')?.textContent).toContain('Refresh planner');
    expect(apiMock.getDaily).toHaveBeenCalledTimes(dailyCalls);
    expect(apiMock.getOptimalWindow).toHaveBeenCalledTimes(plannerCalls);
  });

  it('refreshes its local clock when a background tab becomes visible and cleans up timers', () => {
    const clockBefore = component.now;
    vi.setSystemTime(new Date('2030-01-01T13:00:00Z'));
    document.dispatchEvent(new Event('visibilitychange'));
    fixture.detectChanges();
    expect(component.now).toBe(Date.now());
    expect(component.now).toBeGreaterThan(clockBefore);

    const clockAtDestroy = component.now;
    fixture.destroy();
    fixtureDestroyed = true;
    vi.setSystemTime(new Date('2030-01-01T14:00:00Z'));
    vi.advanceTimersByTime(60_000);
    expect(component.now).toBe(clockAtDestroy);
  });
});
