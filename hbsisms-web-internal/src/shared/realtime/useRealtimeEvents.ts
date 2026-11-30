import { useEffect } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useAuth } from '@/features/auth';
import { isMockMode } from '@/shared/api/config';
import { connectRealtimeStream, type RealtimeEvent } from '@/shared/api/sse';

/** SSE staff → invalidate React Query theo type. */
export function useRealtimeEvents() {
  const { user } = useAuth();
  const queryClient = useQueryClient();

  useEffect(() => {
    if (!user || isMockMode) return undefined;

    const onEvent = (event: RealtimeEvent) => {
      switch (event.type) {
        case 'ORDER_UPDATED':
        case 'PAYMENT_UPDATED':
          void queryClient.invalidateQueries({ queryKey: ['orders'] });
          void queryClient.invalidateQueries({ queryKey: ['order'] });
          break;
        case 'DELIVERY_UPDATED':
          void queryClient.invalidateQueries({ queryKey: ['deliveries'] });
          void queryClient.invalidateQueries({ queryKey: ['orders'] });
          void queryClient.invalidateQueries({ queryKey: ['order'] });
          break;
        case 'PRODUCTION_UPDATED':
          // Ép refetch ngay (không chờ staleTime / interval 3s)
          void queryClient.refetchQueries({ queryKey: ['production-orders'], type: 'all' });
          void queryClient.refetchQueries({ queryKey: ['production-order'], type: 'all' });
          void queryClient.refetchQueries({ queryKey: ['material-issue'], type: 'all' });
          void queryClient.refetchQueries({ queryKey: ['receipt'], type: 'all' });
          break;
        case 'NOTIFICATION':
          void queryClient.invalidateQueries({ queryKey: ['notifications'] });
          break;
        default:
          break;
      }
    };

    return connectRealtimeStream('/events/stream', onEvent);
  }, [user, queryClient]);
}
