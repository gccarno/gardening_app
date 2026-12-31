import { useQuery, useMutation, useQueryClient, type QueryClient } from '@tanstack/react-query';
import {
  fetchGardens,
  fetchGarden,
  fetchDashboard,
  fetchDefaultGarden,
  fetchWateringStatus,
  createGarden,
  updateGarden,
  deleteGarden,
  setDefaultGarden,
  type Garden,
} from '../api/gardens';

export function useGardens() {
  return useQuery({ queryKey: ['gardens'], queryFn: fetchGardens });
}

export function useGarden(id: number) {
  return useQuery({ queryKey: ['gardens', id], queryFn: () => fetchGarden(id), enabled: !!id });
}

export function useDashboard(gardenId?: number) {
  return useQuery({
    queryKey: ['dashboard', gardenId],
    queryFn: () => fetchDashboard(gardenId),
  });
}

export function useDefaultGarden() {
  return useQuery({ queryKey: ['defaultGarden'], queryFn: fetchDefaultGarden });
}

export function useWateringStatus(gardenId?: number) {
  return useQuery({
    queryKey: ['wateringStatus', gardenId],
    queryFn: () => fetchWateringStatus(gardenId!),
    enabled: !!gardenId,
    staleTime: 60_000,
  });
}

// The server looks a new ZIP code up after it answers, so fetch again for the result.
function refetchAfterZipLookup(qc: QueryClient, garden: Garden) {
  if (!garden.zip_code || garden.latitude) return;
  for (const ms of [2_000, 5_000, 12_000, 22_000]) {
    setTimeout(() => qc.invalidateQueries({ queryKey: ['gardens'] }), ms);
  }
}

export function useCreateGarden() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: createGarden,
    onSuccess: (garden) => {
      qc.invalidateQueries({ queryKey: ['gardens'] });
      refetchAfterZipLookup(qc, garden);
    },
  });
}

export function useUpdateGarden() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ id, ...body }: { id: number } & Partial<Garden>) => updateGarden(id, body),
    onSuccess: (garden, { id }) => {
      qc.invalidateQueries({ queryKey: ['gardens'] });
      qc.invalidateQueries({ queryKey: ['gardens', id] });
      refetchAfterZipLookup(qc, garden);
    },
  });
}

export function useDeleteGarden() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: deleteGarden,
    onSuccess: () => qc.invalidateQueries({ queryKey: ['gardens'] }),
  });
}

export function useSetDefaultGarden() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: setDefaultGarden,
    onSuccess: () => qc.invalidateQueries({ queryKey: ['defaultGarden'] }),
  });
}
