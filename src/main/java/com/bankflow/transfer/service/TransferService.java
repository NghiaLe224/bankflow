package com.bankflow.transfer.service;

import com.bankflow.account.entity.AccountEntity;
import com.bankflow.account.enums.AccountStatus;
import com.bankflow.account.repository.AccountRepository;
import com.bankflow.audit.service.AuditService;
import com.bankflow.common.dto.PageResponse;
import com.bankflow.common.exception.*;
import com.bankflow.ledger.service.LedgerService;
import com.bankflow.outbox.service.OutboxService;
import com.bankflow.risk.model.RiskAssessment;
import com.bankflow.risk.model.TransferRiskContext;
import com.bankflow.risk.service.RiskAssessmentService;
import com.bankflow.security.CurrentUserService;
import com.bankflow.transfer.dto.CreateTransferRequest;
import com.bankflow.transfer.dto.TransferResponse;
import com.bankflow.transfer.entity.TransferEntity;
import com.bankflow.transfer.enums.TransferStatus;
import com.bankflow.transfer.event.TransferCompletedEvent;
import com.bankflow.transfer.mapper.TransferMapper;
import com.bankflow.transfer.repository.TransferRepository;
import com.bankflow.transfer.security.TransferAuthorizationPolicy;
import com.bankflow.transfer.specification.TransferSpecification;
import jakarta.persistence.EntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Service
public class TransferService {
    private final TransferRepository transferRepository;
    private final EntityManager entityManager;
    private final AccountRepository accountRepository;
    private final TransferMapper transferMapper;
    private final LedgerService ledgerService;
    private final CurrentUserService currentUserService;
    private final TransferAuthorizationPolicy transferAuthorizationPolicy;
    private final OutboxService outboxService;
    private final AuditService auditService;
    private final RiskAssessmentService riskAssessmentService;

    public TransferService(TransferRepository transferRepository,
                           EntityManager entityManager,
                           AccountRepository accountRepository,
                           TransferMapper transferMapper,
                           LedgerService ledgerService,
                           CurrentUserService currentUserService,
                           TransferAuthorizationPolicy transferAuthorizationPolicy,
                           OutboxService outboxService,
                           AuditService auditService,
                           RiskAssessmentService riskAssessmentService
    ) {
        this.transferRepository = transferRepository;
        this.entityManager = entityManager;
        this.accountRepository = accountRepository;
        this.transferMapper = transferMapper;
        this.ledgerService = ledgerService;
        this.currentUserService = currentUserService;
        this.transferAuthorizationPolicy = transferAuthorizationPolicy;
        this.outboxService = outboxService;
        this.auditService = auditService;
        this.riskAssessmentService = riskAssessmentService;
    }

    @Transactional
    public TransferResponse createTransfer(CreateTransferRequest request) {
        if (request.amount() == null
                || request.amount().signum() <= 0) {
            throw new InvalidTransferException(
                    "Transfer amount must be greater than zero"
            );
        }

        if (request.fromAccountId().equals(request.toAccountId())) {
            throw new InvalidTransferException("Source and destination accounts must be different");
        }

        Long fromId = request.fromAccountId();
        Long toId = request.toAccountId();

        Long firstId = Math.min(fromId, toId);
        Long secondId = Math.max(fromId, toId);

        AccountEntity first = accountRepository.findByIdForUpdate(firstId)
                .orElseThrow(() -> new AccountNotFoundException(firstId));
        AccountEntity second = accountRepository.findByIdForUpdate(secondId)
                .orElseThrow(() -> new AccountNotFoundException(secondId));

        AccountEntity fromAccount = fromId.equals(firstId) ? first : second;
        transferAuthorizationPolicy.assertCanCreateFrom(fromAccount);
        AccountEntity toAccount = toId.equals(secondId) ? second : first;

        if (fromAccount.getStatus() != AccountStatus.ACTIVE) {
            throw new AccountInactiveException(fromAccount.getId());
        }

        if (toAccount.getStatus() != AccountStatus.ACTIVE) {
            throw new AccountInactiveException(toAccount.getId());
        }

        TransferEntity transfer = new TransferEntity(
                fromAccount,
                toAccount,
                request.amount(),
                request.currency(),
                TransferStatus.PENDING
        );

        TransferEntity savedTransfer = transferRepository.saveAndFlush(transfer);

        //capture balance for risk assessment
        BigDecimal balanceBeforeTransfer = fromAccount.getBalance();

        fromAccount.debit(savedTransfer.getAmount());
        toAccount.credit(savedTransfer.getAmount());

        //construct risk context
        TransferRiskContext riskContext = new TransferRiskContext(
                savedTransfer.getAmount(),
                savedTransfer.getCurrency().name(),
                balanceBeforeTransfer
        );

        //evaluate risk
        RiskAssessment riskAssessment = riskAssessmentService.assess(riskContext);

        ledgerService.createBalancedEntries(savedTransfer);
        savedTransfer.markCompleted();

        entityManager.flush();
        entityManager.refresh(savedTransfer);

        TransferCompletedEvent eventPayload = new TransferCompletedEvent(
                savedTransfer.getId(),
                savedTransfer.getFromAccount().getId(),
                savedTransfer.getToAccount().getId(),
                savedTransfer.getAmount(),
                savedTransfer.getCurrency()
        );

        outboxService.enqueue(
                savedTransfer.getId(),
                "TRANSFER",
                "TransferCompleted",
                eventPayload
        );

        auditService.recordTransferCompleted(
                currentUserService.getCurrentUserId(),
                savedTransfer.getId(),
                savedTransfer.getFromAccount().getId(),
                savedTransfer.getToAccount().getId(),
                savedTransfer.getAmount(),
                savedTransfer.getCurrency().name());

        //record risk flag
        if(riskAssessment.isSuspicious()) {
            auditService.recordTransferRiskFlagged(
                    currentUserService.getCurrentUserId(),
                    savedTransfer.getId(),
                    riskContext,
                    riskAssessment
            );
        }

        return transferMapper.toResponse(savedTransfer);
    }

    @Transactional(readOnly = true)
    public TransferResponse findTransferById(Long id) {
        TransferEntity transfer = transferRepository.findById(id)
                .orElseThrow(() -> new TransferNotFoundException(id));

        transferAuthorizationPolicy.assertCanRead(transfer);

        return transferMapper.toResponse(transfer);
    }

    @Transactional(readOnly = true)
    public PageResponse<TransferResponse> getTransferHistory(
            int page,
            int size,
            TransferStatus status,
            Long accountId,
            LocalDateTime from,
            LocalDateTime to) {

        if (from != null && to != null && from.isAfter(to)) {
            throw new InvalidTransferFilterException(
                    "from must be before or equal to to"
            );
        }

        Pageable pageable = PageRequest.of(
                page,
                size,
                Sort.Direction.DESC,
                "createdAt",
                "id"
        );

        Specification<TransferEntity> spec;

        if (transferAuthorizationPolicy.canViewAllHistory()) {
            spec = Specification.unrestricted();
        } else {
            Long currentUserId = currentUserService.getCurrentUserId();
            spec = TransferSpecification.involvesUser(currentUserId);
        }

        if (status != null) {
            spec = spec.and(TransferSpecification.hasStatus(status));
        }

        if (accountId != null) {
            spec = spec.and(TransferSpecification.hasAccount(accountId));
        }

        if (from != null) {
            spec = spec.and(TransferSpecification.createdAtFrom(from));
        }

        if (to != null) {
            spec = spec.and(TransferSpecification.createdAtTo(to));
        }

        Page<TransferEntity> transfers = transferRepository.findAll(spec, pageable);

        return PageResponse.from(transfers.map(transferMapper::toResponse));
    }

}
