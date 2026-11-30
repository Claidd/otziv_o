package com.hunt.otziv.client_chat_control.repository;

import com.hunt.otziv.client_chat_control.model.ClientChatMessage;
import com.hunt.otziv.client_chat_control.model.ClientChatDirection;
import com.hunt.otziv.client_chat_control.model.ClientChatPlatform;
import com.hunt.otziv.client_chat_control.model.ClientChatSenderRole;
import java.util.Optional;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ClientChatMessageRepository extends JpaRepository<ClientChatMessage, Long> {

    boolean existsByPlatformAndChatIdAndDirectionAndSenderRoleNotAndMessageAtGreaterThanEqual(
            ClientChatPlatform platform, String chatId, ClientChatDirection direction,
            ClientChatSenderRole excludedRole, LocalDateTime since);

    Optional<ClientChatMessage> findByPlatformAndChatIdAndExternalMessageId(
            ClientChatPlatform platform,
            String chatId,
            String externalMessageId
    );

    List<ClientChatMessage> findByManager_IdAndMessageAtBetweenOrderByMessageAtAscIdAsc(
            Long managerId,
            LocalDateTime from,
            LocalDateTime to
    );

    /**
     * The manager's messages in [from, to] (inclusive, as the derived query above),
     * limited to chats where the manager's staff replied in [dayFrom, dayTo).
     * Reply statistics of a day only depend on those chats; the day's replied
     * chats are found first and their history is read through the chat index.
     */
    @Query(value = """
        SELECT message.*
        FROM (
            SELECT DISTINCT reply.platform, reply.chat_id
            FROM client_chat_messages reply
            WHERE reply.manager_id = :managerId
              AND reply.sender_role = 'STAFF'
              AND reply.message_at >= :dayFrom
              AND reply.message_at < :dayTo
        ) replied
        JOIN client_chat_messages message
          ON message.platform = replied.platform
         AND message.chat_id = replied.chat_id
        WHERE message.manager_id = :managerId
          AND message.message_at BETWEEN :from AND :to
        ORDER BY message.message_at ASC, message.id ASC
        """, nativeQuery = true)
    List<ClientChatMessage> findManagerHistoryOfChatsRepliedBetween(
            @Param("managerId") Long managerId,
            @Param("dayFrom") LocalDateTime dayFrom,
            @Param("dayTo") LocalDateTime dayTo,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to
    );

    @Query("""
        SELECT message
        FROM ClientChatMessage message
        WHERE message.actorUser.id = (
            SELECT managerUser.id
            FROM Manager manager
            JOIN manager.user managerUser
            WHERE manager.id = :managerId
        )
          AND message.messageAt >= :from
          AND message.messageAt < :to
        ORDER BY message.messageAt ASC, message.id ASC
    """)
    List<ClientChatMessage> findByActorManagerIdAndMessageAtBetweenOrderByMessageAtAscIdAsc(
            @Param("managerId") Long managerId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to
    );

    record ManagerMessagePoint(Long managerId, LocalDateTime messageAt) {
        public Long getManagerId() { return managerId; }
        public LocalDateTime getMessageAt() { return messageAt; }
    }

    @Query("""
        SELECT new com.hunt.otziv.client_chat_control.repository.ClientChatMessageRepository$ManagerMessagePoint(
            manager.id, message.messageAt)
        FROM Manager manager JOIN ClientChatMessage message ON message.actorUser = manager.user
        WHERE manager.id IN :ids AND message.senderRole = com.hunt.otziv.client_chat_control.model.ClientChatSenderRole.STAFF
          AND message.messageAt >= :from AND message.messageAt < :to
        """)
    List<ManagerMessagePoint> staffPointsForManagers(@Param("ids") java.util.Collection<Long> ids,
            @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    List<ClientChatMessage> findByPlatformAndChatIdAndMessageAtBetweenOrderByMessageAtAscIdAsc(
            ClientChatPlatform platform,
            String chatId,
            LocalDateTime from,
            LocalDateTime to
    );

    List<ClientChatMessage> findByPlatformAndChatIdAndDirectionAndMessageAtBetweenOrderByMessageAtAscIdAsc(
            ClientChatPlatform platform,
            String chatId,
            ClientChatDirection direction,
            LocalDateTime from,
            LocalDateTime to
    );

    List<ClientChatMessage> findByPlatformAndChatIdAndSenderRoleAndMessageAtAfterOrderByMessageAtAscIdAsc(
            ClientChatPlatform platform,
            String chatId,
            ClientChatSenderRole senderRole,
            LocalDateTime messageAt
    );

    Optional<ClientChatMessage> findFirstByPlatformAndChatIdAndSenderRoleAndMessageAtBetweenOrderByMessageAtAscIdAsc(
            ClientChatPlatform platform,
            String chatId,
            ClientChatSenderRole senderRole,
            LocalDateTime from,
            LocalDateTime to
    );

    @Modifying
    @Query("""
        UPDATE ClientChatMessage message
        SET message.messageText = '', message.editedText = NULL
        WHERE message.messageAt < :cutoff
          AND ((message.messageText IS NOT NULL AND message.messageText <> '')
               OR message.editedText IS NOT NULL)
    """)
    int anonymizeTextBefore(@Param("cutoff") LocalDateTime cutoff);

    @Modifying
    @Query(value = """
        DELETE FROM client_chat_messages
        WHERE id IN (
            SELECT candidate.id FROM (
                SELECT message.id
                FROM client_chat_messages message
                LEFT JOIN client_chat_unanswered_items unanswered
                  ON unanswered.last_client_message_id = message.id
                WHERE message.message_at < :cutoff
                  AND unanswered.id IS NULL
                ORDER BY message.id
                LIMIT 5000
            ) candidate
        )
    """, nativeQuery = true)
    int deleteUnreferencedBatchBefore(@Param("cutoff") LocalDateTime cutoff);

    /** What the file history needs of a client message; the text is empty once the retention job erased it. */
    interface ClientMessageBrief {
        LocalDateTime getMessageAt();

        ClientChatPlatform getPlatform();

        String getMessageText();
    }

    /** Messages the client wrote to the company's recorded chats in [from, to], newest first. */
    @Query("""
        SELECT message.messageAt AS messageAt, message.platform AS platform, message.messageText AS messageText
        FROM ClientChatMessage message
        WHERE message.company.id = :companyId
          AND message.direction = :direction
          AND message.senderRole = :senderRole
          AND message.messageAt BETWEEN :from AND :to
        ORDER BY message.messageAt DESC, message.id DESC
    """)
    List<ClientMessageBrief> findCompanyMessagesNewestFirst(
            @Param("companyId") Long companyId,
            @Param("direction") ClientChatDirection direction,
            @Param("senderRole") ClientChatSenderRole senderRole,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to,
            org.springframework.data.domain.Pageable limit
    );

    /** Any recorded message of the company, whoever wrote it: the chat is being recorded at all. */
    boolean existsByCompany_IdAndMessageAtGreaterThanEqual(Long companyId, LocalDateTime since);
}
