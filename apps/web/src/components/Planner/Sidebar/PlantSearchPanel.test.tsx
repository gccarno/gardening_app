import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, expect, it, vi } from 'vitest';
import PlantSearchPanel from './PlantSearchPanel';

afterEach(() => vi.unstubAllGlobals());

it('can show only the plants there are seeds for, and search among them', async () => {
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    const q = new URL(url, 'http://x').searchParams;
    const mine = ['Kale', 'Leek'].filter(n => n.toLowerCase().includes(q.get('q') ?? ''));
    const names = q.get('my_seeds') ? mine : ['Abelia'];
    return new Response(JSON.stringify({ entries: names.map((name, i) => ({ id: i + 1, name })) }));
  }));
  render(
    <MemoryRouter>
      <PlantSearchPanel gardenId={1} gardenPlants={[]} canvasPlants={[]} selectedCanvasIds={new Set()}
        selectedPlant={null} setSelectedPlant={() => {}} showGroupInfo={async () => {}}
        showLibInfo={async () => {}} onAddToGarden={async () => {}} onToggleByPlantId={() => {}} />
    </MemoryRouter>,
  );
  fireEvent.click(screen.getByLabelText('Only seeds I have'));
  await screen.findByText('Kale');
  screen.getByText('Leek');

  fireEvent.change(screen.getByPlaceholderText(/^Search 8,000/), { target: { value: 'lee' } });
  await vi.waitFor(() => expect(screen.queryByText('Kale')).toBeNull());
  screen.getByText('Leek');
});
