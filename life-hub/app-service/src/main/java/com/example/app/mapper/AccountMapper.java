package com.example.app.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.app.entity.AccountEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Select;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.List;

public interface AccountMapper extends BaseMapper<AccountEntity> {

    record TermPrincipal(Long accountId, BigDecimal principal) {}

    @Select("""
        <script>
        SELECT account_id AS accountId, SUM(principal) AS principal FROM term_deposits
        WHERE status='active' AND account_id IN
        <foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>
        GROUP BY account_id
        </script>
        """)
    List<TermPrincipal> termDepositPrincipals(@Param("ids") List<Long> ids);

    @Select("SELECT COALESCE(SUM(principal),0) FROM term_deposits WHERE account_id=#{id} AND status='active'")
    BigDecimal termDepositPrincipal(Long id);

    @Select("SELECT COUNT(*) FROM term_deposits WHERE account_id=#{id} OR funding_account_id=#{id} OR payout_account_id=#{id}")
    long termDepositReferences(Long id);

    @Select("SELECT COUNT(*) FROM term_deposit_operations WHERE cash_account_id=#{id}")
    long termOperationReferences(Long id);

    @Select("SELECT id FROM users WHERE id = #{userId} FOR UPDATE")
    Long lockUser(@Param("userId") Long userId);

    /** 同一用户的账务写入串行；锁由数据库事务释放，可跨线程、跨服务实例生效。 */
    default void lockUserForWrite(Long userId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("账务写入必须在事务中执行");
        }
        if (userId == null || lockUser(userId) == null) {
            throw new IllegalArgumentException("用户不存在");
        }
    }

    @Select("SELECT COUNT(*) FROM savings_goal_entries e JOIN transactions t ON t.id=e.transaction_id "
        + "WHERE t.account_id=#{id} OR t.from_account_id=#{id} OR t.to_account_id=#{id}")
    long savingsLinkedTransactions(@Param("id") Long id);

    default int addBalance(Long id, BigDecimal delta) {
        return delta.signum() < 0 ? subtractBalanceIfSufficient(id, delta.negate()) : increaseBalance(id, delta);
    }

    @Update("UPDATE accounts SET current_balance = current_balance + #{delta} WHERE id = #{id}")
    int increaseBalance(@Param("id") Long id, @Param("delta") BigDecimal delta);

    @Update("UPDATE accounts SET current_balance = current_balance - #{amount} "
        + "WHERE id = #{id} AND #{amount} >= 0 AND current_balance >= #{amount}")
    int deductAvailableBalance(@Param("id") Long id, @Param("amount") BigDecimal amount);

    default int subtractBalanceIfSufficient(Long id, BigDecimal amount) {
        if (amount.signum() < 0) throw new IllegalArgumentException("扣款金额不能小于0");
        return deductAvailableBalance(id, amount);
    }
}
