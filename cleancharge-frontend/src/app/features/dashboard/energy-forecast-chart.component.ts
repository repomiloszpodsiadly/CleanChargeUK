import { CommonModule } from '@angular/common';
import { Component, ElementRef, EventEmitter, Input, OnChanges, OnDestroy, Output, ViewChild } from '@angular/core';
import type { Chart as ChartInstance, ChartData, ChartOptions, Plugin } from 'chart.js';

import {
  EnergyForecastResponse,
  ForecastMetricMetadata,
  OptimalWindowResponse,
  ResourceState,
} from '../../core/models/energy.model';
import { FORECAST_MAXIMUM_AGE_MS, FORECAST_REFRESH_AFTER_MS } from '../../shared/forecast-freshness';
import { formatLondonInstant, parseLondonInstant } from '../../shared/london-time';

type LineValue = number | null;

@Component({
  selector: 'app-energy-forecast-chart',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './energy-forecast-chart.component.html',
  styleUrl: './energy-forecast-chart.component.css',
})
export class EnergyForecastChartComponent implements OnChanges, OnDestroy {
  @Input({ required: true }) state: ResourceState<EnergyForecastResponse> = { kind: 'connecting' };
  @Input({ required: true }) plannerState: ResourceState<OptimalWindowResponse> = { kind: 'connecting' };
  @Input() regionName = 'Great Britain · National';
  @Input() regionId: number | null = null;
  @Input() hours = 3;
  @Input() now = Date.now();
  @Output() retry = new EventEmitter<void>();

  private chartCanvasElement: HTMLCanvasElement | null = null;

  @ViewChild('chartCanvas')
  set chartCanvas(reference: ElementRef<HTMLCanvasElement> | undefined) {
    const canvas = reference?.nativeElement ?? null;
    if (canvas === this.chartCanvasElement) return;

    this.chart?.destroy();
    this.chart = null;
    this.chartCanvasElement = canvas;
    this.chartUnavailable = false;
    if (canvas !== null) void this.createChart(canvas);
  }

  private chart: ChartInstance<'line', LineValue[], string> | null = null;
  private destroyed = false;
  private chartInitializationPending = false;
  chartUnavailable = false;
  private readonly formatAxisTime = new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Europe/London',
    day: '2-digit',
    month: 'short',
    hour: '2-digit',
    minute: '2-digit',
    timeZoneName: 'short',
    hourCycle: 'h23',
  });

  get data(): EnergyForecastResponse | null {
    return 'data' in this.state ? this.state.data : null;
  }

  get generationMetadata(): ForecastMetricMetadata | null {
    return this.data?.generation ?? null;
  }

  get intensityMetadata(): ForecastMetricMetadata | null {
    return this.data?.intensity ?? null;
  }

  get recommendationRange(): { startIndex: number; endIndex: number } | null {
    const forecast = this.data;
    if (forecast === null || this.plannerState.kind !== 'ready') return null;
    const recommendation = this.plannerState.data;
    if (recommendation.status !== 'AVAILABLE'
      || recommendation.regionId !== this.regionId
      || recommendation.regionId !== forecast.regionId
      || recommendation.hours !== this.hours
      || recommendation.start === null
      || recommendation.end === null) return null;

    const generationFetchTime = forecast.generation.fetchedAt;
    const plannerGenerationFetchTime = recommendation.generationProvenance?.fetchedAt;
    if (generationFetchTime === null || plannerGenerationFetchTime === undefined
      || parseLondonInstant(generationFetchTime) === null
      || generationFetchTime !== plannerGenerationFetchTime || this.forecastSnapshotExpired) return null;

    const start = parseLondonInstant(recommendation.start);
    const end = parseLondonInstant(recommendation.end);
    const rangeStart = parseLondonInstant(forecast.from);
    const rangeEnd = parseLondonInstant(forecast.to);
    if (start === null || end === null || rangeStart === null || rangeEnd === null
      || this.now >= start || start < rangeStart || end > rangeEnd) return null;

    const startIndex = forecast.slots.findIndex((slot) => parseLondonInstant(slot.from) === start);
    const endSlotIndex = forecast.slots.findIndex((slot) => parseLondonInstant(slot.from) === end);
    const endIndex = endSlotIndex >= 0 ? endSlotIndex : end === rangeEnd ? forecast.slots.length : -1;
    if (startIndex < 0 || endIndex <= startIndex) return null;
    return { startIndex, endIndex };
  }

  formatTime(value: string): string {
    return formatLondonInstant(value);
  }

  formatMetricTime(value: string | null): string {
    return value === null ? 'Fetch time unavailable' : `Fetched ${formatLondonInstant(value)} London time`;
  }

  formatMetricAge(value: string | null): string {
    const fetchedAt = value === null ? null : parseLondonInstant(value);
    if (fetchedAt === null) return 'Age unavailable';
    const ageMinutes = Math.max(0, Math.floor((this.now - fetchedAt) / 60_000));
    if (ageMinutes === 0) return 'Fetched just now';
    if (ageMinutes < 60) return `Fetched ${ageMinutes} ${ageMinutes === 1 ? 'minute' : 'minutes'} ago`;
    const ageHours = Math.floor(ageMinutes / 60);
    const remainingMinutes = ageMinutes % 60;
    return `Fetched ${ageHours} ${ageHours === 1 ? 'hour' : 'hours'}${remainingMinutes === 0 ? '' : ` ${remainingMinutes} min`} ago`;
  }

  freshnessLabel(freshness: ForecastMetricMetadata['freshness']): string {
    if (freshness === 'STALE') return 'Stale at fetch';
    if (freshness === 'FRESH') return 'Fresh at fetch';
    return 'Freshness unavailable';
  }

  get forecastSnapshotExpired(): boolean {
    const forecast = this.data;
    if (forecast === null) return false;
    const timelineEnd = parseLondonInstant(forecast.to);
    if (timelineEnd !== null && this.now >= timelineEnd) return true;
    return this.metricExpired(forecast.generation) || this.metricExpired(forecast.intensity);
  }

  get refreshRecommended(): boolean {
    const forecast = this.data;
    if (forecast === null) return false;
    return this.metricNeedsRefresh(forecast.generation)
      || this.metricNeedsRefresh(forecast.intensity);
  }

  retryChart(): void {
    this.chartUnavailable = false;
    if (this.chartCanvasElement !== null) void this.createChart(this.chartCanvasElement);
  }

  axisTime(value: string): string {
    const epoch = parseLondonInstant(value);
    return epoch === null ? 'Unknown time' : this.formatAxisTime.format(new Date(epoch));
  }

  ngOnChanges(): void {
    this.updateChart();
  }

  ngOnDestroy(): void {
    this.destroyed = true;
    this.chart?.destroy();
    this.chart = null;
  }

  private async createChart(canvas: HTMLCanvasElement): Promise<void> {
    if (this.chartCanvasElement !== canvas || this.chartInitializationPending || this.destroyed || this.chartUnavailable) return;
    this.chartInitializationPending = true;

    try {
      const { default: Chart } = await import('chart.js/auto');
      if (this.destroyed || this.chartCanvasElement !== canvas) return;

      const highlightPlugin: Plugin<'line'> = {
      id: 'recommended-window-highlight',
      beforeDatasetsDraw: (chart) => {
        const range = this.recommendationRange;
        if (range === null) return;
        const xScale = chart.scales['x'];
        const { left, right, top, bottom } = chart.chartArea;
        const startX = xScale.getPixelForValue(range.startIndex);
        const endX = range.endIndex >= (chart.data.labels?.length ?? 0)
          ? right
          : xScale.getPixelForValue(range.endIndex);
        const context = chart.ctx;
        context.save();
        context.fillStyle = 'rgba(16, 185, 129, 0.12)';
        context.fillRect(Math.max(left, startX), top, Math.min(right, endX) - Math.max(left, startX), bottom - top);
        context.restore();
      },
      afterDatasetsDraw: (chart) => {
        const range = this.recommendationRange;
        if (range === null) return;
        const xScale = chart.scales['x'];
        const { right, top, bottom } = chart.chartArea;
        const startX = xScale.getPixelForValue(range.startIndex);
        const endX = range.endIndex >= (chart.data.labels?.length ?? 0)
          ? right
          : xScale.getPixelForValue(range.endIndex);
        const context = chart.ctx;
        context.save();
        context.strokeStyle = '#10b981';
        context.lineWidth = 1.5;
        context.setLineDash([4, 4]);
        for (const x of [startX, endX]) {
          context.beginPath();
          context.moveTo(x, top);
          context.lineTo(x, bottom);
          context.stroke();
        }
        context.restore();
      },
      };

      const configuration = {
        type: 'line' as const,
        data: this.emptyData(),
        options: this.options(),
        plugins: [highlightPlugin],
      };
      this.chart = new Chart(canvas, configuration);
      this.chartUnavailable = false;
      this.updateChart();
    } catch {
      // The semantic table remains available if the optional chart chunk cannot load.
      this.chart?.destroy();
      this.chart = null;
      if (!this.destroyed && this.chartCanvasElement === canvas) this.chartUnavailable = true;
    } finally {
      this.chartInitializationPending = false;
      const currentCanvas = this.chartCanvasElement;
      if (!this.destroyed && this.chart === null && currentCanvas !== null && currentCanvas !== canvas
        && !this.chartUnavailable) {
        void this.createChart(currentCanvas);
      }
    }
  }

  private metricExpired(metadata: ForecastMetricMetadata): boolean {
    const fetchedAt = metadata.fetchedAt === null ? null : parseLondonInstant(metadata.fetchedAt);
    return fetchedAt !== null && this.now - fetchedAt > FORECAST_MAXIMUM_AGE_MS;
  }

  private metricNeedsRefresh(metadata: ForecastMetricMetadata): boolean {
    if (metadata.fetchedAt === null) return false;
    const fetchedAt = parseLondonInstant(metadata.fetchedAt);
    return fetchedAt !== null && this.now - fetchedAt >= FORECAST_REFRESH_AFTER_MS;
  }

  private updateChart(): void {
    if (this.chart === null) return;
    const data = this.data;
    this.chart.data.labels = data?.slots.map((slot) => slot.from) ?? [];
    this.chart.data.datasets = data === null ? [] : [
      {
        label: 'Clean generation',
        data: data.slots.map((slot) => slot.cleanEnergyPercentage),
        yAxisID: 'y',
        borderColor: '#2dd4bf',
        backgroundColor: '#2dd4bf',
        borderWidth: 2.5,
        pointRadius: 0,
        pointHoverRadius: 4,
        tension: 0.25,
        spanGaps: false,
      },
      {
        label: 'Carbon intensity forecast',
        data: data.slots.map((slot) => slot.carbonIntensity?.forecast ?? null),
        yAxisID: 'y1',
        borderColor: '#38bdf8',
        backgroundColor: '#38bdf8',
        borderWidth: 2,
        pointRadius: 0,
        pointHoverRadius: 4,
        tension: 0.2,
        spanGaps: false,
      },
      {
        label: 'Carbon intensity actual',
        data: data.slots.map((slot) => slot.carbonIntensity?.actual ?? null),
        yAxisID: 'y1',
        borderColor: '#a78bfa',
        backgroundColor: '#a78bfa',
        borderWidth: 2,
        borderDash: [6, 4],
        pointRadius: 0,
        pointHoverRadius: 4,
        tension: 0.2,
        spanGaps: false,
      },
    ];
    this.chart.update('none');
  }

  private emptyData(): ChartData<'line', LineValue[], string> {
    return { labels: [], datasets: [] };
  }

  private options(): ChartOptions<'line'> {
    return {
      responsive: true,
      maintainAspectRatio: false,
      animation: false,
      normalized: true,
      interaction: { intersect: false, mode: 'index' },
      plugins: {
        legend: { display: false },
        tooltip: {
          callbacks: {
            title: (items) => {
              const slot = this.data?.slots[items[0]?.dataIndex ?? -1];
              return slot === undefined ? '' : this.formatTime(slot.from);
            },
            label: (item) => {
              if (item.raw === null || item.raw === undefined) return `${item.dataset.label}: no data`;
              const value = Number(item.raw);
              return item.dataset.yAxisID === 'y'
                ? `${item.dataset.label}: ${value.toFixed(1)}%`
                : `${item.dataset.label}: ${value} gCO2/kWh`;
            },
          },
        },
      },
      scales: {
        x: {
          grid: { color: 'rgba(145, 164, 181, 0.10)' },
          border: { color: 'rgba(145, 164, 181, 0.24)' },
          ticks: {
            color: '#91a4b5',
            maxRotation: 0,
            autoSkip: false,
            callback: (value, index, ticks) => {
              const plotWidth = this.chart?.chartArea.width ?? 600;
              const labelCount = Math.max(2, Math.floor(plotWidth / 120));
              const tickStep = Math.max(1, Math.ceil((ticks.length - 1) / (labelCount - 1)));
              return index === 0 || index === ticks.length - 1 || index % tickStep === 0
                ? this.axisTime(String(this.chart?.data.labels?.[index] ?? value))
                : '';
            },
          },
          title: { display: true, text: 'Time in London', color: '#91a4b5' },
        },
        y: {
          min: 0,
          max: 100,
          grid: { color: 'rgba(145, 164, 181, 0.10)' },
          border: { color: 'rgba(145, 164, 181, 0.24)' },
          ticks: { color: '#2dd4bf', callback: (value) => `${value}%` },
          title: { display: true, text: 'Clean generation', color: '#2dd4bf' },
        },
        y1: {
          type: 'linear',
          position: 'right',
          beginAtZero: true,
          grid: { drawOnChartArea: false },
          border: { color: 'rgba(145, 164, 181, 0.24)' },
          ticks: { color: '#38bdf8' },
          title: { display: true, text: 'gCO2/kWh', color: '#38bdf8' },
        },
      },
    };
  }
}
