import { ComponentFixture, TestBed } from '@angular/core/testing';
import Chart from 'chart.js/auto';
import { ForecastMetricMetadata, EnergyForecastResponse, OptimalWindowResponse } from '../../core/models/energy.model';
import { EnergyForecastChartComponent } from './energy-forecast-chart.component';

vi.mock('chart.js/auto', () => {
  class ChartMock {
    static instances: ChartMock[] = [];
    data: { labels: string[]; datasets: { label: string; data: (number | null)[]; spanGaps?: boolean; yAxisID?: string }[] };
    options: unknown;
    destroyed = false;
    updateCount = 0;

    constructor(_element: unknown, configuration: { data: ChartMock['data']; options: unknown }) {
      this.data = configuration.data;
      this.options = configuration.options;
      ChartMock.instances.push(this);
    }

    update(): void { this.updateCount += 1; }
    destroy(): void { this.destroyed = true; }
  }

  return { default: ChartMock };
});

interface TestChart {
  data: { labels: string[]; datasets: { label: string; data: (number | null)[]; spanGaps?: boolean; yAxisID?: string }[] };
  destroyed: boolean;
}

describe('EnergyForecastChartComponent', () => {
  const from = '2025-10-26T00:00:00Z';
  const slots = [
    { from, to: '2025-10-26T00:30:00Z', cleanEnergyPercentage: 0, carbonIntensity: { forecast: 0, actual: null, unit: 'gCO2/kWh' as const } },
    { from: '2025-10-26T00:30:00Z', to: '2025-10-26T01:00:00Z', cleanEnergyPercentage: null, carbonIntensity: null },
    { from: '2025-10-26T01:00:00Z', to: '2025-10-26T01:30:00Z', cleanEnergyPercentage: 55.5, carbonIntensity: { forecast: null, actual: 120, unit: 'gCO2/kWh' as const } },
  ];
  const metadata = (validSlots: number, status: ForecastMetricMetadata['status']): ForecastMetricMetadata => ({
    expectedSlots: 3,
    validSlots,
    coveragePercentage: validSlots * 100 / 3,
    status,
    fetchedAt: '2025-10-25T23:58:00Z',
    publishedAt: null,
    freshness: 'STALE',
  });
  const forecast = (): EnergyForecastResponse => ({
    regionId: 13,
    source: 'fixture',
    asOf: from,
    from,
    to: '2025-10-26T01:30:00Z',
    intervalMinutes: 30,
    generation: metadata(2, 'PARTIAL'),
    intensity: metadata(2, 'PARTIAL'),
    slots,
  });
  const planner = (): OptimalWindowResponse => ({
    source: 'fixture',
    region: 'London',
    regionId: 13,
    asOf: from,
    hours: 1,
    status: 'AVAILABLE',
    start: '2025-10-26T00:30:00Z',
    end: '2025-10-26T01:30:00Z',
    averageCleanEnergyPercentage: 55.5,
    expectedSlots: 96,
    validSlots: 2,
    coveragePercentage: 2 * 100 / 96,
    coverageStatus: 'PARTIAL',
    freshness: 'STALE',
    generationProvenance: { fetchedAt: '2025-10-25T23:58:00Z', publishedAt: null },
    intensityProvenance: { fetchedAt: '2025-10-25T23:57:00Z', publishedAt: null },
  });

  let fixture: ComponentFixture<EnergyForecastChartComponent>;
  let component: EnergyForecastChartComponent;
  const chartMocks = Chart as unknown as { instances: TestChart[] };

  beforeEach(async () => {
    chartMocks.instances.length = 0;
    await TestBed.configureTestingModule({ imports: [EnergyForecastChartComponent] }).compileComponents();
    fixture = TestBed.createComponent(EnergyForecastChartComponent);
    component = fixture.componentInstance;
    component.state = { kind: 'partial', data: forecast() };
    component.plannerState = { kind: 'ready', data: planner() };
    component.regionId = 13;
    component.hours = 1;
    component.now = Date.parse(from);
    fixture.detectChanges();
    await vi.waitFor(() => expect(chartMocks.instances).toHaveLength(1));
  });

  afterEach(() => fixture.destroy());

  it('keeps real zero separate from missing slots and separates actual from forecast series', () => {
    const chart = chartMocks.instances[0];
    expect(chart.data.labels).toHaveLength(3);
    expect(chart.data.datasets.map((dataset) => dataset.label)).toEqual([
      'Clean generation', 'Carbon intensity forecast', 'Carbon intensity actual',
    ]);
    expect(chart.data.datasets[0].data).toEqual([0, null, 55.5]);
    expect(chart.data.datasets[1].data).toEqual([0, null, null]);
    expect(chart.data.datasets[2].data).toEqual([null, null, 120]);
    expect(chart.data.datasets.every((dataset) => dataset.spanGaps === false)).toBe(true);
    expect(fixture.nativeElement.textContent).toContain('0%');
    expect(fixture.nativeElement.textContent).toContain('0 gCO2/kWh');
    expect(fixture.nativeElement.textContent).toContain('No data');
    expect(fixture.nativeElement.textContent).toContain('No forecast');
  });

  it('offers a keyboard-accessible table, describes units, and labels a stale source honestly', () => {
    const summary = fixture.nativeElement.querySelector('details > summary') as HTMLElement;
    const table = fixture.nativeElement.querySelector('table') as HTMLTableElement;
    expect(summary.textContent).toContain('accessible half-hour data table');
    expect(table.querySelector('caption')?.textContent).toContain('UTC intervals');
    expect(table.querySelectorAll('th[scope="col"]')).toHaveLength(4);
    expect(fixture.nativeElement.textContent).toContain('Stale');
    expect(fixture.nativeElement.textContent).toContain('last successful snapshot');
    expect(fixture.nativeElement.textContent).toContain('Fetched Sun, 26 Oct 2025');
    expect(fixture.nativeElement.textContent).toContain('00:58 BST London time');
  });

  it('highlights a recommendation only for the same region, duration and visible future range', () => {
    expect(component.recommendationRange).toEqual({ startIndex: 1, endIndex: 3 });
    component.regionId = 5;
    expect(component.recommendationRange).toBeNull();
    component.regionId = 13;
    component.hours = 2;
    expect(component.recommendationRange).toBeNull();
    component.hours = 1;
    component.now = Date.parse('2025-10-26T00:30:00Z');
    expect(component.recommendationRange).toBeNull();
  });

  it('labels repeated autumn clock times with different London offsets', () => {
    const bst = component.axisTime('2025-10-26T00:30:00Z');
    const gmt = component.axisTime('2025-10-26T01:30:00Z');
    expect(bst).toContain('BST');
    expect(gmt).toContain('GMT');
    expect(bst).not.toBe(gmt);
  });

  it('creates the chart when timeline data arrives after the component view', async () => {
    const previousCharts = chartMocks.instances.length;
    const delayedFixture = TestBed.createComponent(EnergyForecastChartComponent);
    delayedFixture.detectChanges();
    expect(chartMocks.instances).toHaveLength(previousCharts);

    delayedFixture.componentRef.setInput('state', { kind: 'ready', data: forecast() });
    delayedFixture.detectChanges();
    expect(delayedFixture.nativeElement.querySelector('canvas')).not.toBeNull();
    await vi.waitFor(() => expect(chartMocks.instances).toHaveLength(previousCharts + 1));
    delayedFixture.destroy();
    expect(chartMocks.instances.at(-1)?.destroyed).toBe(true);
  });

  it('destroys the chart when its dashboard component is removed', () => {
    const chart = chartMocks.instances[0];
    component.ngOnDestroy();
    expect(chart.destroyed).toBe(true);
  });
});
