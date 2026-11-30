import { useEffect } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useAuth } from '@/features/auth';
import { notificationsApi } from '@/features/notifications/api';
import { isMockMode } from '@/shared/api/config';
import { connectRealtimeStream, type RealtimeEvent } from '@/shared/api/sse';
import { useToast } from '@/shared/ui';

function toastMessage(title: string, body: string | null | undefined) {
  const t = title.trim();
  const b = (body ?? '').trim();
  if (!b) return t;
  const joined = `${t} — ${b}`;
  return joined.length > 140 ? `${joined.slice(0, 137)}…` : joined;
}

/** SSE staff → invalidate React Query theo type; NOTIFICATION thêm toast góc màn hình. */
export function useRealtimeEvents() {
  const { user } = useAuth();
  const queryClient = useQueryClient();
  const toast = useToast();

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
          void (async () => {
            try {
              const list = await notificationsApi.list();
              queryClient.setQueryData(['notifications'], list);
              const n = event.id != null ? list.find((row) => Number(row.id) === Number(event.id)) : list[0];
              if (n && !n.isRead) {
                toast.info(toastMessage(n.title, n.body));
              }
            } catch {
              void queryClient.invalidateQueries({ queryKey: ['notifications'] });
            }
          })();
          break;
        default:
          break;
      }
    };

    return connectRealtimeStream('/events/stream', onEvent);
  }, [user, queryClient, toast]);
}
