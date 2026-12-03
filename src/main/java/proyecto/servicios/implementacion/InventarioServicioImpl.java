package proyecto.servicios.implementacion;

import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import proyecto.dto.*;
import proyecto.entidades.*;
import proyecto.repositorios.*;
import proyecto.servicios.interfaces.InventarioServicio;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Transactional
public class InventarioServicioImpl implements InventarioServicio {

    private final InventarioRepository inventarioRepository;
    private final ProductoRepository productoRepository;
    private final SedeRepository sedeRepository;
    private final MovimientoInventarioRepository movimientoRepository;
    private final ProductoMateriaPrimaRepository productoMateriaPrimaRepository;
    private final MateriaPrimaSedeRepository materiaPrimaSedeRepository;
    private final NotificacionStockMinimoService notificacionStockMinimoService;

    // ===============================
    // LISTADOS
    // ===============================

    @Override
    public List<InventarioDTO> listarPorSede(Long sedeId) {
        return inventarioRepository.findVisiblesBySedeIdOrderByProductoCodigoAsc(sedeId)
                .stream()
                .map(this::toDTO)
                .toList();
    }

    @Override
    public InventarioDTO obtenerPorProductoYSede(Long productoId, Long sedeId) {
        Inventario inventario = inventarioRepository
                .findVisibleByProductoCodigoAndSedeId(productoId, sedeId)
                .orElseThrow(() -> new RuntimeException("Inventario no encontrado"));
        return toDTO(inventario);
    }

    // ===============================
    // ENTRADAS
    // ===============================

    @Override
    public void registrarEntrada(Long productoId, Long sedeId, Integer cantidad) {
        Producto producto = productoRepository.findByCodigoParaOperacionStock(productoId)
                .orElseThrow(() -> new RuntimeException("Producto no existe"));
        validarControlStock(producto);

        if (!producto.getMateriasPrimas().isEmpty()) {
            throw new RuntimeException(
                    "No se permiten entradas manuales a productos con materia prima"
            );
        }

        Inventario inventario = obtenerOcrearInventario(productoId, sedeId);
        inventario.setEntradas(inventario.getEntradas() + cantidad);
        inventario.cambiarStock(inventario.getStockActual() + cantidad, "ENTRADA", "Entrada de producto");

        inventarioRepository.save(inventario);
        notificacionStockMinimoService.evaluarYNotificar(inventario, calcularStockReal(inventario));
    }

    // ===============================
    // SALIDAS / VENTAS
    // ===============================

    @Transactional
    @Override
    public void registrarSalida(Long productoId, Long sedeId, Integer cantidad, String observacion) {
        Producto producto = productoRepository.findByCodigoParaOperacionStock(productoId)
                .orElseThrow(() -> new RuntimeException("Producto no existe"));
        validarControlStock(producto);

        Inventario inventario = obtenerOcrearInventario(productoId, sedeId);
        Sede sede = inventario.getSede();

        if (!producto.getMateriasPrimas().isEmpty()) {
            consumirMateriaPrimaPorReceta(producto, sede, cantidad);
            inventario.setSalidas(inventario.getSalidas() + cantidad);
        } else {
            int stockDisponible = calcularStockReal(inventario);

            if (stockDisponible < cantidad) {
                throw new RuntimeException("Stock insuficiente");
            }

            inventario.setSalidas(inventario.getSalidas() + cantidad);
            inventario.cambiarStock(inventario.getStockActual() - cantidad, "SALIDA_MANUAL", observacion);
        }

        inventarioRepository.save(inventario);

        MovimientoInventario movimiento = new MovimientoInventario();
        movimiento.setProducto(producto);
        movimiento.setSede(sede);
        movimiento.setTipo(TipoMovimiento.SALIDA);
        movimiento.setCantidad(cantidad);
        movimiento.setObservacion(observacion);
        movimientoRepository.save(movimiento);
        notificacionStockMinimoService.evaluarYNotificar(inventario, calcularStockReal(inventario));
    }

    // ===============================
    // PERDIDAS
    // ===============================

    @Override
    public void registrarPerdida(Long productoId, Long sedeId, Integer cantidad) {
        Producto producto = productoRepository.findByCodigoParaOperacionStock(productoId)
                .orElseThrow(() -> new RuntimeException("Producto no existe"));
        validarControlStock(producto);

        Inventario inventario = obtenerOcrearInventario(productoId, sedeId);
        Sede sede = inventario.getSede();

        if (!producto.getMateriasPrimas().isEmpty()) {
            // validar y descontar materias primas
            for (ProductoMateriaPrima pmp : producto.getMateriasPrimas()) {
                MateriaPrimaSede mpSede = materiaPrimaSedeRepository
                        .findByMateriaPrimaAndSede(pmp.getMateriaPrima(), sede)
                        .orElseThrow(() -> new RuntimeException(
                                "No hay " + pmp.getMateriaPrima().getNombre() + " en esta sede"
                        ));
                double mlPerdidos = pmp.getMlConsumidos() * cantidad;
                if (mpSede.getCantidadActualMl() < mlPerdidos) {
                    throw new RuntimeException("Materia prima insuficiente: " + mpSede.getMateriaPrima().getNombre());
                }
            }
            for (ProductoMateriaPrima pmp : producto.getMateriasPrimas()) {
                MateriaPrimaSede mpSede = materiaPrimaSedeRepository
                        .findByMateriaPrimaAndSede(pmp.getMateriaPrima(), sede).get();
                mpSede.cambiarStock(mpSede.getCantidadActualMl() - pmp.getMlConsumidos() * cantidad,
                        "PERDIDA", producto.getCodigo(), "Perdida de producto");
            }
            inventario.setPerdidas(inventario.getPerdidas() + cantidad);
        } else {
            int stockDisponible = calcularStockReal(inventario);

            if (stockDisponible < cantidad) {
                throw new RuntimeException("Stock insuficiente");
            }

            inventario.setPerdidas(inventario.getPerdidas() + cantidad);
            inventario.cambiarStock(inventario.getStockActual() - cantidad, "PERDIDA", "Perdida de producto");
        }

        inventarioRepository.save(inventario);
        notificacionStockMinimoService.evaluarYNotificar(inventario, calcularStockReal(inventario));
    }

    // ===============================
    // MOVIMIENTOS MANUALES
    // ===============================

    @Override
    public void registrarMovimiento(MovimientoInventarioDTO dto) {
        Producto producto = productoRepository.findByCodigoParaOperacionStock(dto.productoId())
                .orElseThrow(() -> new RuntimeException("Producto no existe"));
        validarControlStock(producto);

        if (!producto.getMateriasPrimas().isEmpty() && dto.tipo() == TipoMovimiento.ENTRADA) {
            throw new RuntimeException("No se permiten entradas manuales a productos con materia prima");
        }

        Sede sede = sedeRepository.findById(dto.sedeId())
                .orElseThrow(() -> new RuntimeException("Sede no existe"));

        Inventario inventario = obtenerOcrearInventario(dto.productoId(), dto.sedeId());

        switch (dto.tipo()) {
            case ENTRADA -> {
                inventario.setEntradas(inventario.getEntradas() + dto.cantidad());
                inventario.cambiarStock(inventario.getStockActual() + dto.cantidad(), "ENTRADA", dto.observacion());
            }
            case SALIDA -> {
                if (!producto.getMateriasPrimas().isEmpty()) {
                    consumirMateriaPrimaPorReceta(producto, sede, dto.cantidad());
                } else if (inventario.getStockActual() < dto.cantidad()) {
                    throw new RuntimeException("Stock insuficiente");
                }
                inventario.setSalidas(inventario.getSalidas() + dto.cantidad());
                if (producto.getMateriasPrimas().isEmpty()) {
                    inventario.cambiarStock(inventario.getStockActual() - dto.cantidad(), "SALIDA_MANUAL", dto.observacion());
                }
            }
            case PERDIDA -> {

                // ?? PRODUCTO CON RECETA (vasos, preparados, etc.)
                if (!producto.getMateriasPrimas().isEmpty()) {

                    // 1?? Validar materia prima suficiente
                    for (ProductoMateriaPrima pmp : producto.getMateriasPrimas()) {

                        MateriaPrimaSede mpSede = materiaPrimaSedeRepository
                                .findByMateriaPrimaAndSede(
                                        pmp.getMateriaPrima(),
                                        sede
                                )
                                .orElseThrow(() -> new RuntimeException(
                                        "No hay " + pmp.getMateriaPrima().getNombre() + " en esta sede"
                                ));

                        double mlNecesarios = pmp.getMlConsumidos() * dto.cantidad();

                        if (mpSede.getCantidadActualMl() < mlNecesarios) {
                            throw new RuntimeException(
                                    "Materia prima insuficiente: " + pmp.getMateriaPrima().getNombre()
                            );
                        }
                    }

                    // 2?? Descontar materia prima
                    for (ProductoMateriaPrima pmp : producto.getMateriasPrimas()) {

                        MateriaPrimaSede mpSede = materiaPrimaSedeRepository
                                .findByMateriaPrimaAndSede(
                                        pmp.getMateriaPrima(),
                                        sede
                                )
                                .get();

                        double mlNecesarios = pmp.getMlConsumidos() * dto.cantidad();

                        mpSede.cambiarStock(mpSede.getCantidadActualMl() - mlNecesarios,
                                "PERDIDA", producto.getCodigo(), dto.observacion());
                    }

                    // 3?? Registrar perdida (solo historico)
                    inventario.setPerdidas(
                            inventario.getPerdidas() + dto.cantidad()
                    );

                    // ? NO se toca stockActual

                }
                // ?? PRODUCTO NORMAL (sin receta)
                else {

                    if (inventario.getStockActual() < dto.cantidad()) {
                        throw new RuntimeException("Stock insuficiente");
                    }

                    inventario.setPerdidas(
                            inventario.getPerdidas() + dto.cantidad()
                    );

                    inventario.cambiarStock(inventario.getStockActual() - dto.cantidad(), "PERDIDA", dto.observacion());
                }
            }

        }

        inventarioRepository.save(inventario);

        MovimientoInventario movimiento = new MovimientoInventario();
        movimiento.setProducto(producto);
        movimiento.setSede(sede);
        movimiento.setTipo(dto.tipo());
        movimiento.setCantidad(dto.cantidad());
        movimiento.setObservacion(dto.observacion());
        movimientoRepository.save(movimiento);
        notificacionStockMinimoService.evaluarYNotificar(inventario, calcularStockReal(inventario));
    }

    // ===============================
    // INVENTARIO DEL DIA
    // ===============================

    @Override
    public void actualizarStockMinimo(Long productoId, Long sedeId, Integer stockMinimo) {
        if (stockMinimo == null || stockMinimo < 0) {
            throw new IllegalArgumentException("El stock minimo debe ser mayor o igual a 0");
        }

        Inventario inventario = obtenerOcrearInventario(productoId, sedeId);
        validarControlStock(inventario.getProducto());
        inventario.setStockMinimo(stockMinimo);

        if (stockMinimo == 0) {
            inventario.setAlertaStockMinimoActiva(false);
        }

        inventarioRepository.save(inventario);
        notificacionStockMinimoService.evaluarYNotificar(inventario, calcularStockReal(inventario));
    }

    @Override
    public List<InventarioDelDia> obtenerInventarioDia(
            Long sedeId,
            LocalDateTime fechaInicio,
            LocalDateTime fechaFin
    ) {

        // ===============================
        // 1?? INVENTARIO BASE POR SEDE
        // ===============================
        List<Inventario> inventarios =
                inventarioRepository.findVisiblesBySedeIdOrderByProductoCodigoAsc(sedeId);

        // ===============================
        // 2?? MOVIMIENTOS DEL DIA
        // [productoId, ventas, perdidas, salidasManuales, entradas]
        // ===============================
        List<Object[]> movimientos =
                movimientoRepository.resumenMovimientosDelDia(
                        sedeId, fechaInicio, fechaFin
                );

        List<Object[]> movimientosPosteriores =
                movimientoRepository.resumenMovimientosPosteriores(
                        sedeId, fechaFin
                );

        Map<Long, int[]> movimientosMap = new HashMap<>();
        Map<Long, Integer> movimientosPosterioresMap = new HashMap<>();

        for (Object[] row : movimientos) {
            movimientosMap.put(
                    (Long) row[0],
                    new int[]{
                            ((Number) row[1]).intValue(), // ventas
                            ((Number) row[2]).intValue(), // perdidas
                            ((Number) row[3]).intValue(), // salidas manuales
                            ((Number) row[4]).intValue()  // entradas
                    }
            );
        }

        for (Object[] row : movimientosPosteriores) {
            movimientosPosterioresMap.put(
                    (Long) row[0],
                    ((Number) row[1]).intValue()
            );
        }

        // ===============================
        // 3?? ARMAR INVENTARIO DEL DIA
        // ===============================
        return inventarios.stream().map(inv -> {

            Producto producto = inv.getProducto();
            Long codigoProducto = producto.getCodigo();

            boolean tieneReceta = !producto.getMateriasPrimas().isEmpty();

            // -------------------------------
            // MOVIMIENTOS DEL PRODUCTO
            // -------------------------------
            int[] datos = movimientosMap.getOrDefault(
                    codigoProducto,
                    new int[]{0, 0, 0, 0}
            );

            int ventas = datos[0];
            int perdidas = datos[1];
            int salidasManuales = datos[2];
            int entradas = datos[3];

            // -------------------------------
            // STOCK ACTUAL
            // -------------------------------
            int stockActual;

            if (tieneReceta) {
                stockActual = calcularStockDesdeMateriaPrima(
                        producto, sedeId
                );
            } else {
                int stockActualVigente = calcularStockReal(inv);
                int ajustePosterior = movimientosPosterioresMap.getOrDefault(
                        codigoProducto,
                        0
                );
                stockActual = stockActualVigente - ajustePosterior;
            }

            // -------------------------------
            // STOCK INICIAL
            // -------------------------------
            int stockInicial;

            if (tieneReceta) {
                // Producto elaborado
                stockInicial = stockActual
                        + ventas
                        + perdidas
                        + salidasManuales
                        - entradas;
            } else {
                // Producto normal
                stockInicial = stockActual
                        - entradas
                        + ventas
                        + perdidas
                        + salidasManuales;
            }

            // -------------------------------
            // PRECIO Y TOTAL
            // -------------------------------
            double precio = producto.getPrecioVenta();
            double totalVendido = ventas * precio;

            return new InventarioDelDia(
                    codigoProducto,
                    producto.getNombre(),
                    stockInicial,
                    entradas,
                    salidasManuales,
                    perdidas,
                    ventas,
                    stockActual,
                    precio,
                    totalVendido,
                    tieneReceta
            );

        }).toList();
    }


    // ===============================
    // METODOS PRIVADOS
    // ===============================

    private Inventario obtenerOcrearInventario(Long productoId, Long sedeId) {
        return inventarioRepository
                .findVisibleByProductoCodigoAndSedeId(productoId, sedeId)
                .orElseGet(() -> {
                    Producto producto = productoRepository.findByCodigoParaOperacionStock(productoId)
                            .orElseThrow(() -> new RuntimeException("Producto no existe"));
                    validarControlStock(producto);
                    Sede sede = sedeRepository.findById(sedeId)
                            .orElseThrow(() -> new RuntimeException("Sede no existe"));
                    if (producto.getEmpresa() == null
                            || sede.getEmpresa() == null
                            || !producto.getEmpresa().getNit().equals(sede.getEmpresa().getNit())) {
                        throw new RuntimeException("El producto no pertenece a la empresa de la sede");
                    }
                    Inventario nuevo = new Inventario();
                    nuevo.setProducto(producto);
                    nuevo.setSede(sede);
                    nuevo.setStockActual(0);
                    nuevo.setEntradas(0);
                    nuevo.setSalidas(0);
                    nuevo.setPerdidas(0);
                    nuevo.setStockMinimo(0);
                    nuevo.setAlertaStockMinimoActiva(false);
                    return inventarioRepository.save(nuevo);
                });
    }

    private InventarioDTO toDTO(Inventario inv) {
        int stockReal = calcularStockReal(inv);
        return new InventarioDTO(
                inv.getId(),
                inv.getProducto().getCodigo(),
                inv.getProducto().getNombre(),
                stockReal,
                inv.getEntradas(),
                inv.getSalidas(),
                inv.getPerdidas(),
                inv.getStockMinimo(),
                inv.getProducto().getPrecioVenta(),
                inv.getProducto().getCodigoBarras(),
                inv.getProducto().isControlaStock()
        );
    }

    private void consumirMateriaPrimaPorReceta(Producto producto, Sede sede, Integer cantidad) {
        for (ProductoMateriaPrima pmp : producto.getMateriasPrimas()) {
            MateriaPrimaSede mpSede = materiaPrimaSedeRepository
                    .findByMateriaPrimaAndSede(pmp.getMateriaPrima(), sede)
                    .orElseThrow(() -> new RuntimeException(
                            "No hay " + pmp.getMateriaPrima().getNombre() + " en esta sede"
                    ));
            double mlNecesarios = pmp.getMlConsumidos() * cantidad;
            if (mpSede.getCantidadActualMl() < mlNecesarios) {
                throw new RuntimeException("Materia prima insuficiente: " + mpSede.getMateriaPrima().getNombre());
            }
        }

        for (ProductoMateriaPrima pmp : producto.getMateriasPrimas()) {
            MateriaPrimaSede mpSede = materiaPrimaSedeRepository
                    .findByMateriaPrimaAndSede(pmp.getMateriaPrima(), sede)
                    .orElseThrow(() -> new RuntimeException(
                            "No hay " + pmp.getMateriaPrima().getNombre() + " en esta sede"
                    ));

            double mlNecesarios = pmp.getMlConsumidos() * cantidad;
            mpSede.cambiarStock(mpSede.getCantidadActualMl() - mlNecesarios,
                    "SALIDA_MANUAL", producto.getCodigo(), "Salida manual de producto");
        }
    }

    private int calcularStockReal(Inventario inv) {
        Producto p = inv.getProducto();

        // ?? Si NO tiene receta ? stock normal
        if (p.getMateriasPrimas().isEmpty()) {
            return inv.getStockActual();
        }

        Sede sede = inv.getSede();
        int maxUnidades = Integer.MAX_VALUE;

        for (ProductoMateriaPrima pmp : p.getMateriasPrimas()) {

            MateriaPrimaSede mpSede = materiaPrimaSedeRepository
                    .findByMateriaPrimaCodigoAndSedeId(
                            pmp.getMateriaPrima().getCodigo(),
                            sede.getId()
                    )
                    .orElse(null);

            if (mpSede == null) {
                System.out.println(
                        "? MP no encontrada en sede: "
                                + pmp.getMateriaPrima().getNombre()
                                + " | producto: " + p.getNombre()
                );
                return 0; // no se puede producir ni 1 unidad
            }

            int posibles = (int) (mpSede.getCantidadActualMl() / pmp.getMlConsumidos());
            maxUnidades = Math.min(maxUnidades, posibles);
        }

        return maxUnidades;
    }




    // ===============================
    // REPORTES
    // ===============================

    @Override
    public List<PerdidasDetalleDTO> obtenerPerdidasDetalladasPorRango(Long sedeId, LocalDateTime inicio, LocalDateTime fin) {
        return inventarioRepository.obtenerPerdidasDetalladasPorRango(sedeId, inicio, fin);
    }

    private int calcularStockDesdeMateriaPrima(Producto producto, Long sedeId) {

        List<ProductoMateriaPrima> receta =
                productoMateriaPrimaRepository.findByProductoCodigo(producto.getCodigo());

        int stock = Integer.MAX_VALUE;

        for (ProductoMateriaPrima pmp : receta) {

            MateriaPrimaSede mpSede = materiaPrimaSedeRepository
                    .findByMateriaPrimaCodigoAndSedeId(
                            pmp.getMateriaPrima().getCodigo(),
                            sedeId
                    )
                    .orElse(null);

            if (mpSede == null) {
                return 0;
            }

            int unidades = (int) Math.floor(
                    mpSede.getCantidadActualMl() / pmp.getMlConsumidos()
            );

            stock = Math.min(stock, unidades);
        }

        return stock == Integer.MAX_VALUE ? 0 : stock;
    }

    @Override
    public List<MateriaPrimaInventarioDTO> obtenerInventarioMateriaPrimaDia(
            Long sedeId,
            LocalDateTime inicio,
            LocalDateTime fin
    ) {

        List<MateriaPrimaSede> materias = materiaPrimaSedeRepository.findBySedeIdOrderByIdAsc(sedeId);

        return materias.stream().map(mpSede -> {

            MateriaPrima mp = mpSede.getMateriaPrima();

            double stockActual = mpSede.getCantidadActualMl();

            double entradas = 0;   // aun no existen
            double perdidas = 0;   // aun no existen

            double vendidas = calcularConsumoPorVentas(
                    mp.getCodigo(),
                    sedeId,
                    inicio,
                    fin
            );

            double stockInicial = stockActual + vendidas;

            return new MateriaPrimaInventarioDTO(
                    mp.getCodigo(),
                    mp.getNombre(),
                    stockInicial,
                    entradas,
                    0,
                    perdidas,
                    vendidas,
                    stockActual
            );

        }).toList();
    }

    @Override
    public InventarioAjustableResponseDTO listarInventarioAjustablePorSede(Long sedeId) {
        List<InventarioAjustableItemDTO> productos = inventarioRepository
                .findProductosSueltosBySedeIdOrderByProductoCodigoAsc(sedeId)
                .stream()
                .map(inv -> new InventarioAjustableItemDTO(
                        inv.getProducto().getCodigo(),
                        TipoInventarioAjustable.PRODUCTO,
                        inv.getProducto().getNombre(),
                        (double) inv.getStockActual()
                ))
                .toList();

        List<InventarioAjustableItemDTO> materiasPrimas = materiaPrimaSedeRepository
                .findActivasBySedeIdOrderByMateriaPrimaNombreAsc(sedeId)
                .stream()
                .map(mpSede -> new InventarioAjustableItemDTO(
                        mpSede.getMateriaPrima().getCodigo(),
                        TipoInventarioAjustable.MATERIA_PRIMA,
                        mpSede.getMateriaPrima().getNombre(),
                        mpSede.getCantidadActualMl()
                ))
                .toList();

        List<InventarioAjustableItemDTO> items = new java.util.ArrayList<>(productos.size() + materiasPrimas.size());
        items.addAll(productos);
        items.addAll(materiasPrimas);

        return new InventarioAjustableResponseDTO(sedeId, items);
    }

    @Override
    public AjusteManualMasivoResponseDTO ajustarInventarioManual(Long sedeId, List<AjusteManualItemDTO> items) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("Debe enviar al menos un item para ajustar");
        }

        Map<String, Boolean> itemsProcesados = new HashMap<>();
        List<AjusteManualResultadoItemDTO> resultado = new java.util.ArrayList<>();

        for (AjusteManualItemDTO item : items) {
            if (item.id() == null || item.tipo() == null || item.stockNuevo() == null) {
                throw new IllegalArgumentException("Todos los items deben tener id, tipo y stockNuevo");
            }

            if (item.stockNuevo() < 0) {
                throw new IllegalArgumentException("El stock nuevo debe ser mayor o igual a 0");
            }

            String llave = item.tipo().name() + ":" + item.id();
            if (itemsProcesados.putIfAbsent(llave, true) != null) {
                throw new IllegalArgumentException("Hay items repetidos en la solicitud: " + llave);
            }

            AjusteManualResultadoItemDTO ajuste;
            switch (item.tipo()) {
                case PRODUCTO -> ajuste = ajustarProductoSuelto(sedeId, item);
                case MATERIA_PRIMA -> ajuste = ajustarMateriaPrima(sedeId, item);
                default -> throw new IllegalArgumentException("Tipo de inventario no soportado");
            }

            if (ajuste != null) {
                resultado.add(ajuste);
            }
        }

        return new AjusteManualMasivoResponseDTO(sedeId, resultado.size(), resultado);
    }

    private double calcularConsumoPorVentas(
            Long materiaPrimaCodigo,
            Long sedeId,
            LocalDateTime inicio,
            LocalDateTime fin
    ) {

        // ?? Traer ventas por producto en el dia
        List<Object[]> ventas = movimientoRepository
                .resumenMovimientosDelDia(sedeId, inicio, fin);

        double totalConsumido = 0;

        for (Object[] row : ventas) {
            Long productoId = (Long) row[0];
            int cantidadVendida = ((Number) row[1]).intValue(); // ventas

            if (cantidadVendida <= 0) continue;

            // ?? Buscar receta del producto
            List<ProductoMateriaPrima> receta =
                    productoMateriaPrimaRepository.findByProductoCodigo(productoId);

            for (ProductoMateriaPrima pmp : receta) {
                if (pmp.getMateriaPrima().getCodigo().equals(materiaPrimaCodigo)) {
                    totalConsumido += pmp.getMlConsumidos() * cantidadVendida;
                }
            }
        }

        return totalConsumido;
    }

    @Override
    public void registrarMovimientoMateriaPrima(MovimientoMateriaPrimaDTO dto) {

        if (dto.cantidad() <= 0) {
            throw new IllegalArgumentException("La cantidad debe ser mayor a 0");
        }

        MateriaPrimaSede mpSede = materiaPrimaSedeRepository
                .findByMateriaPrimaCodigoAndSedeId(
                        dto.materiaPrimaId(),
                        dto.sedeId()
                )
                .orElseThrow(() ->
                        new RuntimeException("Materia prima no encontrada para la sede")
                );

        double stockActual = mpSede.getCantidadActualMl(); // ? AQUI

        if ("ENTRADA".equals(dto.tipo())) {
            mpSede.cambiarStock(stockActual + dto.cantidad(), "ENTRADA", null, "Entrada de materia prima");
        } else if ("SALIDA".equals(dto.tipo())) {

            if (stockActual < dto.cantidad()) {
                throw new RuntimeException("Stock insuficiente");
            }

            mpSede.cambiarStock(stockActual - dto.cantidad(), "SALIDA_MANUAL", null, "Salida manual de materia prima");
        } else {
            throw new IllegalArgumentException("Tipo de movimiento invalido");
        }

        materiaPrimaSedeRepository.save(mpSede);
    }

    private AjusteManualResultadoItemDTO ajustarProductoSuelto(Long sedeId, AjusteManualItemDTO item) {
        if (!esEntero(item.stockNuevo())) {
            throw new IllegalArgumentException("El stock de un producto debe ser un numero entero");
        }

        Inventario inventario = inventarioRepository
                .findVisibleByProductoCodigoAndSedeId(item.id(), sedeId)
                .orElseThrow(() -> new RuntimeException("Producto no encontrado en la sede"));
        validarControlStock(inventario.getProducto());

        if (productoMateriaPrimaRepository.existsByProductoCodigo(item.id())) {
            throw new RuntimeException("No se puede ajustar manualmente un producto con receta");
        }

        double stockAnterior = inventario.getStockActual();
        if (stockAnterior == item.stockNuevo()) {
            return null;
        }

        inventario.setStockActual(item.stockNuevo().intValue());
        inventarioRepository.save(inventario);
        notificacionStockMinimoService.evaluarYNotificar(inventario, calcularStockReal(inventario));

        return new AjusteManualResultadoItemDTO(
                item.id(),
                TipoInventarioAjustable.PRODUCTO,
                stockAnterior,
                (double) inventario.getStockActual()
        );
    }

    private AjusteManualResultadoItemDTO ajustarMateriaPrima(Long sedeId, AjusteManualItemDTO item) {
        MateriaPrimaSede materiaPrimaSede = materiaPrimaSedeRepository
                .findByMateriaPrimaCodigoAndSedeId(item.id(), sedeId)
                .orElseThrow(() -> new RuntimeException("Materia prima no encontrada en la sede"));

        if (!materiaPrimaSede.isActiva() || !materiaPrimaSede.getMateriaPrima().isActiva()) {
            throw new RuntimeException("La materia prima no esta activa en la sede");
        }

        double stockAnterior = materiaPrimaSede.getCantidadActualMl();
        if (Double.compare(stockAnterior, item.stockNuevo()) == 0) {
            return null;
        }

        materiaPrimaSede.setCantidadActualMl(item.stockNuevo());
        materiaPrimaSedeRepository.save(materiaPrimaSede);

        return new AjusteManualResultadoItemDTO(
                item.id(),
                TipoInventarioAjustable.MATERIA_PRIMA,
                stockAnterior,
                materiaPrimaSede.getCantidadActualMl()
        );
    }

    private void validarControlStock(Producto producto) {
        if (!producto.isControlaStock()) {
            throw new IllegalArgumentException("El producto no tiene control de stock activo");
        }
    }

    private boolean esEntero(Double valor) {
        return valor != null && Math.floor(valor) == valor;
    }


}



