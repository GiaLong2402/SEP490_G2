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
          // refetchType all: list/count đang unmount (đang ở trang chi tiết) cũng bị đánh dấu + refetch khi active lại
          void queryClient.invalidateQueries({ queryKey: ['production-orders'], refetchType: 'all' });
          void queryClient.invalidateQueries({ queryKey: ['production-order'], refetchType: 'all' });
          void queryClient.invalidateQueries({ queryKey: ['material-issue'], refetchType: 'all' });
          void queryClient.invalidateQueries({ queryKey: ['receipt'], refetchType: 'all' });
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
