package com.echcherqaoui.orderflow.order.model;

import com.echcherqaoui.orderflow.order.repository.OrderRepository;
import com.echcherqaoui.orderflow.order.support.WithPostgres;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.echcherqaoui.orderflow.order.model.enums.SagaStep.INVENTORY_RESERVED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class OrderItemEntityConstraintIT implements WithPostgres {

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private OrderRepository orderRepository;

    private Order createAndPersistOrder() {
        Order order = new Order()
              .setId(UUID.randomUUID())
              .setUserId("user-" + UUID.randomUUID())
              .setCartId("cart-" + UUID.randomUUID())
              .setCurrentSagaStep(INVENTORY_RESERVED)
              .setTotalAmountCents(1000L);

        return orderRepository.saveAndFlush(order);
    }

    private static UUID insertBaseOrder(EntityManager em) {
        UUID id = UUID.randomUUID();
        em.createNativeQuery("""
            INSERT INTO orders (id, user_id, cart_id, status, current_saga_step, cancellation_reason, total_amount_cents, version, created_at, updated_at)
            VALUES (:id, 'user1', :cartId, 'PENDING', 'INVENTORY_RESERVED', 'NONE', 1000, 0, now(), now())
        """).setParameter("id", id)
              .setParameter("cartId", "cart-" + id)
              .executeUpdate();

        return id;
    }

    /** Valid row by default: every column is supplied, so a test only breaks the one it targets. */
    private static void insertItem(EntityManager em, UUID id, UUID orderId, UUID itemId,
                                   String userId, String claimState) {
        em.createNativeQuery("""
            INSERT INTO order_items (id, order_id, item_id, user_id, claim_state)
            VALUES (:id, :orderId, :itemId, :userId, :claimState)
        """).setParameter("id", id)
              .setParameter("orderId", orderId)
              .setParameter("itemId", itemId)
              .setParameter("userId", userId)
              .setParameter("claimState", claimState)
              .executeUpdate();
    }

    private static void insertItem(EntityManager em, UUID orderId, UUID itemId,
                                   String userId, String claimState) {
        insertItem(em, UUID.randomUUID(), orderId, itemId, userId, claimState);
    }

    private static Stream<Arguments> notNullConstraintCases() {
        return Stream.of(
              Arguments.of(
                    "NULL order_id via native INSERT",
                    (Consumer<EntityManager>) em -> em.createNativeQuery("""
                        INSERT INTO order_items (id, order_id, item_id, user_id, claim_state)
                        VALUES (gen_random_uuid(), NULL, gen_random_uuid(), 'user1', 'PENDING')
                    """).executeUpdate(),
                    "order_id"
              ),
              Arguments.of(
                    "NULL item_id via native INSERT",
                    (Consumer<EntityManager>) em -> em.createNativeQuery("""
                        INSERT INTO order_items (id, order_id, item_id, user_id, claim_state)
                        VALUES (gen_random_uuid(), :orderId, NULL, 'user1', 'PENDING')
                    """).setParameter("orderId", insertBaseOrder(em))
                          .executeUpdate(),
                    "item_id"
              ),
              Arguments.of(
                    "NULL user_id via native INSERT",
                    (Consumer<EntityManager>) em -> em.createNativeQuery("""
                        INSERT INTO order_items (id, order_id, item_id, user_id, claim_state)
                        VALUES (gen_random_uuid(), :orderId, gen_random_uuid(), NULL, 'PENDING')
                    """).setParameter("orderId", insertBaseOrder(em))
                          .executeUpdate(),
                    "user_id"
              ),
              Arguments.of(
                    "NULL claim_state via native INSERT",
                    (Consumer<EntityManager>) em -> em.createNativeQuery("""
                        INSERT INTO order_items (id, order_id, item_id, user_id, claim_state)
                        VALUES (gen_random_uuid(), :orderId, gen_random_uuid(), 'user1', NULL)
                    """).setParameter("orderId", insertBaseOrder(em))
                          .executeUpdate(),
                    "claim_state"
              )
        );
    }

    @Nested
    @DisplayName("Valid Boundary Conditions")
    class ValidBoundaries {

        @Test
        @DisplayName("Persists valid OrderItem via parent Order cascade")
        void validOrderItem_persistsSuccessfully() {
            Order order = createAndPersistOrder();
            order.addItem(new OrderItem()
                  .setItemId(UUID.randomUUID())
                  .setUserId(order.getUserId()));

            assertThatCode(() -> orderRepository.saveAndFlush(order)).doesNotThrowAnyException();

            Order reloaded = orderRepository.findById(order.getId()).orElseThrow();
            assertThat(reloaded.getItems()).hasSize(1);
        }
    }

    @Nested
    @DisplayName("Active claim uniqueness")
    class ActiveClaimUniqueness {

        @Test
        @DisplayName("Same user + same item in two live orders is rejected")
        void duplicateActiveClaim_rejected() {
            UUID itemId = UUID.randomUUID();
            insertItem(entityManager, insertBaseOrder(entityManager), itemId, "user1", "PENDING");
            UUID secondOrder = insertBaseOrder(entityManager);

            assertThatThrownBy(() -> insertItem(entityManager, secondOrder, itemId, "user1", "PENDING"))
                  .isInstanceOfAny(PersistenceException.class, DataIntegrityViolationException.class)
                  .satisfies(e -> assertThat(NestedExceptionUtils.getRootCause(e))
                        .hasMessageContaining("uk_order_items_active_claim"));
        }

        @Test
        @DisplayName("OWNED counts as active, so it blocks a second claim too")
        void ownedClaim_blocksSecondClaim() {
            UUID itemId = UUID.randomUUID();
            insertItem(entityManager, insertBaseOrder(entityManager), itemId, "user1", "OWNED");
            UUID secondOrder = insertBaseOrder(entityManager);

            assertThatThrownBy(() -> insertItem(entityManager, secondOrder, itemId, "user1", "PENDING"))
                  .isInstanceOfAny(PersistenceException.class, DataIntegrityViolationException.class)
                  .satisfies(e -> assertThat(NestedExceptionUtils.getRootCause(e))
                        .hasMessageContaining("uk_order_items_active_claim"));
        }

        @Test
        @DisplayName("A RELEASED row does not block a new claim for the same user and item")
        void releasedClaim_doesNotBlockNewClaim() {
            UUID itemId = UUID.randomUUID();
            insertItem(entityManager, insertBaseOrder(entityManager), itemId, "user1", "RELEASED");
            UUID secondOrder = insertBaseOrder(entityManager);

            assertThatCode(() -> insertItem(entityManager, secondOrder, itemId, "user1", "PENDING"))
                  .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("Many RELEASED rows for the same user and item can coexist")
        void multipleReleasedRows_allowed() {
            UUID itemId = UUID.randomUUID();
            insertItem(entityManager, insertBaseOrder(entityManager), itemId, "user1", "RELEASED");

            UUID secondOrder = insertBaseOrder(entityManager);
            assertThatCode(() -> insertItem(entityManager, secondOrder, itemId, "user1", "RELEASED"))
                  .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("Different users can claim the same item")
        void differentUsers_sameItem_allowed() {
            UUID itemId = UUID.randomUUID();
            insertItem(entityManager, insertBaseOrder(entityManager), itemId, "user1", "PENDING");
            UUID secondOrder = insertBaseOrder(entityManager);

            assertThatCode(() -> insertItem(entityManager, secondOrder, itemId, "user2", "PENDING"))
                  .doesNotThrowAnyException();
        }
    }

    @Test
    @DisplayName("Foreign key failure when referenced order_id does not exist")
    void orderItem_invalidForeignKey_triggersFkConstraint() {
        UUID nonExistentOrderId = UUID.randomUUID();

        assertThatThrownBy(() ->
              insertItem(entityManager, nonExistentOrderId, UUID.randomUUID(), "user1", "PENDING"))
              .isInstanceOfAny(PersistenceException.class, DataIntegrityViolationException.class)
              .satisfies(e -> assertThat(NestedExceptionUtils.getRootCause(e))
                    .hasMessageContaining("fk_order_items_orders")
              );
    }

    @ParameterizedTest(name = "[{index}] DB rejects {0}")
    @MethodSource("notNullConstraintCases")
    void notNullConstraints_areEnforced(String description,
                                        Consumer<EntityManager> queryRunner,
                                        String expectedColumnSnippet) {
        assertThatThrownBy(() -> queryRunner.accept(entityManager))
              .isInstanceOfAny(PersistenceException.class, DataIntegrityViolationException.class)
              .satisfies(e -> assertThat(NestedExceptionUtils.getRootCause(e))
                    .hasMessageContaining(expectedColumnSnippet)
              );
    }

    @Test
    @DisplayName("Duplicate primary key triggers order_items_pkey constraint")
    void duplicatePrimaryKey_rejectedByPkConstraint() {
        Order order = createAndPersistOrder();
        UUID rowId = UUID.randomUUID();

        insertItem(entityManager, rowId, order.getId(), UUID.randomUUID(), "user1", "PENDING");

        // different item id, so only the primary key can collide
        assertThatThrownBy(() ->
              insertItem(entityManager, rowId, order.getId(), UUID.randomUUID(), "user1", "PENDING"))
              .isInstanceOfAny(PersistenceException.class, DataIntegrityViolationException.class)
              .satisfies(e -> assertThat(NestedExceptionUtils.getRootCause(e))
                    .hasMessageContaining("order_items_pkey")
              );
    }
}