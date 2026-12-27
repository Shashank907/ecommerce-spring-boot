package com.shashank.ecommerce.inventory.service.impl;

import com.shashank.ecommerce.exception.ResourceNotFoundException;
import com.shashank.ecommerce.inventory.dto.InventoryDto;
import com.shashank.ecommerce.inventory.dto.UpdateInventoryRequestDto;
import com.shashank.ecommerce.inventory.entity.Inventory;
import com.shashank.ecommerce.inventory.repository.InventoryRepository;
import com.shashank.ecommerce.inventory.service.InventoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class InventoryServiceImpl implements InventoryService {

    private final InventoryRepository inventoryRepository;

    @Override

    public InventoryDto getInventoryByProductId(Long productId) {

        Inventory inventory = inventoryRepository.findByProductId(productId)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Inventory not found for product: " + productId));

        return mapToDto(inventory);
    }

    @Override
    @Transactional
    public InventoryDto updateInventory(
            Long productId,
            UpdateInventoryRequestDto request) {

        Inventory inventory = inventoryRepository.findByProductIdForUpdate(productId)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Inventory not found for product: " + productId));

        // Only orders and payments change the reserved quantity
        if (request.getQuantity() < inventory.getReservedQuantity()) {
            throw new IllegalArgumentException(
                    "Stock cannot be less than the reserved quantity: "
                            + inventory.getReservedQuantity()
            );
        }

        inventory.setQuantity(request.getQuantity());

        Inventory savedInventory = inventoryRepository.save(inventory);

        return mapToDto(savedInventory);
    }

    @Override
    @Transactional
    public void reserveStock(Long productId, Integer quantity) {

        Inventory inventory = inventoryRepository
                .findByProductIdForUpdate(productId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Inventory not found for product: " + productId
                        ));

        int availableQuantity =
                inventory.getQuantity() - inventory.getReservedQuantity();

        if (availableQuantity < quantity) {
            throw new IllegalArgumentException(
                    "Insufficient stock for product: "
                            + inventory.getProduct().getName()
            );
        }

        inventory.setReservedQuantity(
                inventory.getReservedQuantity() + quantity
        );

        inventoryRepository.save(inventory);
    }

    @Override
    @Transactional
    public void consumeStock(Long productId, Integer quantity) {

        Inventory inventory = inventoryRepository
                .findByProductIdForUpdate(productId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Inventory not found for product: " + productId
                        ));

        if (inventory.getReservedQuantity() < quantity) {
            throw new IllegalArgumentException(
                    "Insufficient reserved stock for product: " + productId
            );
        }

        inventory.setQuantity(
                inventory.getQuantity() - quantity
        );

        inventory.setReservedQuantity(
                inventory.getReservedQuantity() - quantity
        );

        inventoryRepository.save(inventory);
    }

    @Override
    @Transactional
    public void releaseStock(Long productId, Integer quantity) {

        Inventory inventory = inventoryRepository
                .findByProductIdForUpdate(productId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Inventory not found for product: " + productId
                        ));

        int newReservedQuantity =
                inventory.getReservedQuantity() - quantity;

        if (newReservedQuantity < 0) {
            throw new IllegalArgumentException(
                    "Invalid reserved quantity"
            );
        }

        inventory.setReservedQuantity(newReservedQuantity);

        inventoryRepository.save(inventory);
    }
    @Override
    @Transactional
    public void restoreStock(Long productId, Integer quantity) {

        Inventory inventory = inventoryRepository
                .findByProductIdForUpdate(productId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Inventory not found for product: " + productId
                        ));

        inventory.setQuantity(
                inventory.getQuantity() + quantity
        );

        inventoryRepository.save(inventory);
    }

    private InventoryDto mapToDto(Inventory inventory) {

        int availableQuantity =
                inventory.getQuantity() - inventory.getReservedQuantity();

        return new InventoryDto(
                inventory.getId(),
                inventory.getProduct().getId(),
                inventory.getQuantity(),
                inventory.getReservedQuantity(),
                availableQuantity
        );
    }
}