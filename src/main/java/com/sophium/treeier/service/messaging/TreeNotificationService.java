package com.sophium.treeier.service.messaging;

import com.sophium.treeier.dto.TreeUpdateNotification;
import com.sophium.treeier.service.ChangelogService;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@RequiredArgsConstructor
public class TreeNotificationService {

    private final SimpMessagingTemplate messagingTemplate;
    private final ChangelogService changelogService;

    /**
     * Records the changelog entry inside the current transaction (so it is rolled back together with the change)
     * and publishes the WebSocket notification only after that transaction has committed, so clients never
     * refetch a state that is not yet visible or that is later rolled back.
     */
    public void notify(TreeUpdateNotification notification) {
        changelogService.record(notification);

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publish(notification);
                }
            });
        } else {
            publish(notification);
        }
    }

    private void publish(TreeUpdateNotification notification) {
        messagingTemplate.convertAndSend("/topic/tree/" + notification.getTreeId(), notification);
    }
}
