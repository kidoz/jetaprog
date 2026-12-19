package su.kidoz.jetaprog.lsp.protocol

/** Two-stage hierarchy requests. Items must be expanded by the provider that prepared them. */
public interface HierarchyProvider {
    // ========================================================================
    // Call Hierarchy
    // ========================================================================

    /**
     * Prepare call hierarchy at a position.
     *
     * @param params Position parameters
     * @return List of call hierarchy items at the position
     */
    public suspend fun prepareCallHierarchy(params: CallHierarchyPrepareParams): List<LspCallHierarchyItem>

    /**
     * Get incoming calls for a call hierarchy item.
     *
     * @param params Call hierarchy item
     * @return List of incoming calls
     */
    public suspend fun callHierarchyIncomingCalls(
        params: CallHierarchyIncomingCallsParams,
    ): List<LspCallHierarchyIncomingCall>

    /**
     * Get outgoing calls for a call hierarchy item.
     *
     * @param params Call hierarchy item
     * @return List of outgoing calls
     */
    public suspend fun callHierarchyOutgoingCalls(
        params: CallHierarchyOutgoingCallsParams,
    ): List<LspCallHierarchyOutgoingCall>

    // ========================================================================
    // Type Hierarchy
    // ========================================================================

    /**
     * Prepare type hierarchy at a position.
     *
     * @param params Position parameters
     * @return List of type hierarchy items at the position
     */
    public suspend fun prepareTypeHierarchy(params: TypeHierarchyPrepareParams): List<LspTypeHierarchyItem>

    /**
     * Get supertypes for a type hierarchy item.
     *
     * @param params Type hierarchy item
     * @return List of supertype items
     */
    public suspend fun typeHierarchySupertypes(params: TypeHierarchySupertypesParams): List<LspTypeHierarchyItem>

    /**
     * Get subtypes for a type hierarchy item.
     *
     * @param params Type hierarchy item
     * @return List of subtype items
     */
    public suspend fun typeHierarchySubtypes(params: TypeHierarchySubtypesParams): List<LspTypeHierarchyItem>
}
