import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import Seeds from './Seeds';

const seed = (id: number, name: string, date: string | null) => ({
  id, name, library_id: 9, variety: null, amount: 'plenty', packet_year: null, notes: null,
  sow_indoor_weeks: null, direct_sow_offset: null, photo: null, image_filename: null,
  sowing: date && { date, where: 'indoors' },
});

const json = (data: unknown, status = 200) => new Response(JSON.stringify(data), { status });
let calls: { url: string; method: string; body: unknown }[];
let photoStatus: number;

beforeEach(() => {
  calls = [];
  photoStatus = 200;
  URL.createObjectURL = () => 'blob:x';
  URL.revokeObjectURL = () => {};
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit = {}) => {
    const method = init.method ?? 'GET';
    calls.push({ url, method, body: typeof init.body === 'string' ? JSON.parse(init.body) : init.body });
    if (url.endsWith('/gardens')) return json([{ id: 3, name: 'Backyard' }]);
    if (url.startsWith('/api/library')) return json({ entries: [{ id: 9, name: 'Tomato', type: 'vegetable' }] });
    if (url.endsWith('/photo')) return json({ detail: 'Could not read that photo' }, photoStatus);
    if (url.endsWith('/add-to-garden')) return json({ plant_name: 'Kale', due_date: '2099-03-04' });
    if (method === 'GET') {
      return json({
        has_frost_date: true,
        seeds: [seed(1, 'Kale', '2099-03-04'), seed(2, 'Mystery', null), seed(3, 'Pea', '2000-01-01')],
      });
    }
    return json(seed(4, 'Tomato', null));
  }));
});
afterEach(() => vi.unstubAllGlobals());

async function open() {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter><Seeds /></MemoryRouter>
    </QueryClientProvider>,
  );
  await screen.findByText('Kale');
}

describe('My seeds', () => {
  it('sorts seeds into sow now, coming up and no dates', async () => {
    await open();
    const section = (title: string) => within(screen.getByText(title).closest('section')!);
    section('Sow now').getByText('Pea');
    section('Coming up').getByText('Sow indoors from Mar 4');
    section('No sowing dates yet').getByText('Mystery');
  });

  it('saves a seed picked from the library, with packet dates and a photo', async () => {
    await open();
    fireEvent.click(screen.getByText('+ Add seeds'));
    fireEvent.change(screen.getByLabelText('Plant *'), { target: { value: 'tom' } });
    fireEvent.click(await screen.findByRole('button', { name: /Tomato/ }));
    fireEvent.change(screen.getByLabelText('Weeks from the last frost to sow outdoors'), { target: { value: '2' } });
    fireEvent.change(screen.getByLabelText('Before or after the last frost'), { target: { value: 'before' } });
    fireEvent.change(screen.getByLabelText('Packet photo'), {
      target: { files: [new File(['x'], 'p.jpg', { type: 'image/jpeg' })] },
    });
    fireEvent.click(screen.getByText('Save'));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(calls.find(c => c.method === 'POST' && c.url === '/api/seeds')?.body)
      .toMatchObject({ name: 'Tomato', library_id: 9, direct_sow_offset: -2, sow_indoor_weeks: null });
    expect(calls.some(c => c.url === '/api/seeds/4/photo' && c.body instanceof FormData)).toBe(true);
  });

  it('says so when the seed was saved but its photo was not', async () => {
    photoStatus = 400;
    await open();
    fireEvent.click(screen.getByText('+ Add seeds'));
    fireEvent.change(screen.getByLabelText('Plant *'), { target: { value: 'Tomato' } });
    fireEvent.change(screen.getByLabelText('Packet photo'), { target: { files: [new File(['x'], 'p.txt')] } });
    fireEvent.click(screen.getByText('Save'));
    await screen.findByText(/Tomato was saved, but not the change to its photo: Could not read that photo/);
  });

  it('adds a seed to the garden and gives the task date', async () => {
    await open();
    fireEvent.click(within(screen.getByText('Kale').closest('li')!).getByText('Add to garden'));
    await screen.findByText(/Kale added to Backyard, with a sowing task for Mar 4/);
    expect(calls.find(c => c.url.endsWith('/add-to-garden'))).toMatchObject({
      url: '/api/seeds/1/add-to-garden', body: { garden_id: 3 },
    });
  });
});
