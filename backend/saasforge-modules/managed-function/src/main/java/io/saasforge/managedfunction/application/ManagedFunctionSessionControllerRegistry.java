package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.port.ManagedFunctionSessionController;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public final class ManagedFunctionSessionControllerRegistry {

    private final Map<ManagedFunctionPlatform, ManagedFunctionSessionController> controllers;

    public ManagedFunctionSessionControllerRegistry(List<ManagedFunctionSessionController> controllers) {
        if (controllers == null) {
            throw new IllegalArgumentException("controllers are required");
        }
        EnumMap<ManagedFunctionPlatform, ManagedFunctionSessionController> indexed =
                new EnumMap<>(ManagedFunctionPlatform.class);
        for (ManagedFunctionSessionController controller : controllers) {
            if (controller == null || controller.platform() == null) {
                throw new IllegalArgumentException("session controller platform is required");
            }
            if (controller.platform() == ManagedFunctionPlatform.GENERIC
                    || controller.platform() == ManagedFunctionPlatform.HUAWEI_FUNCTIONGRAPH) {
                throw new IllegalArgumentException("session controller is not supported for " + controller.platform());
            }
            if (indexed.putIfAbsent(controller.platform(), controller) != null) {
                throw new IllegalArgumentException("duplicate session controller for " + controller.platform());
            }
        }
        this.controllers = Map.copyOf(indexed);
    }

    public ManagedFunctionSessionController require(ManagedFunctionTargetSnapshot target) {
        if (target == null) {
            throw new IllegalArgumentException("target is required");
        }
        ManagedFunctionSessionController controller = controllers.get(target.platform());
        if (controller == null) {
            throw new IllegalStateException("no managed function session controller for " + target.platform());
        }
        return controller;
    }
}
