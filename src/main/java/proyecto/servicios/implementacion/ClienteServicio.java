package proyecto.servicios.implementacion;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import proyecto.dto.*;
import proyecto.entidades.*;
import proyecto.repositorios.*;
import proyecto.utils.JWTUtils;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional
public class ClienteServicio {
    private final ClienteRepository clienteRepository;
    private final AdministradorRepository administradorRepository;
    private final VendedorRepository vendedorRepository;
    private final ProductoRepository productoRepository;
    private final PrecioClienteProductoRepository precioClienteProductoRepository;
    private final JWTUtils jwtUtils;

    @Transactional(readOnly = true)
    public List<ClienteDTO> listar(String authorization) {
        Empresa empresa = empresaAutenticada(authorization);
        return clienteRepository.findByEmpresaNitAndActivoTrueOrderByNombreAsc(empresa.getNit())
                .stream().map(ClienteDTO::desde).toList();
    }

    public ClienteDTO crear(String authorization, ClienteCrearDTO dto) {
        Cliente cliente = new Cliente();
        cliente.setEmpresa(empresaAutenticada(authorization));
        cliente.setNombre(dto.nombre());
        cliente.setDocumento(dto.documento());
        cliente.setTelefono(dto.telefono());
        cliente.setCorreo(dto.correo());
        cliente.setDireccion(dto.direccion());
        return ClienteDTO.desde(clienteRepository.save(cliente));
    }

    public ClienteDTO actualizar(String authorization, Long id, ClienteActualizarDTO dto) {
        Empresa empresa = empresaAutenticada(authorization);
        Cliente cliente = clienteRepository.findByIdAndEmpresaNit(id, empresa.getNit())
                .filter(c -> Boolean.TRUE.equals(c.getActivo()))
                .orElseThrow(() -> new IllegalArgumentException("Cliente no encontrado o inactivo en su empresa"));
        cliente.setNombre(dto.nombre());
        cliente.setDocumento(dto.documento());
        cliente.setTelefono(dto.telefono());
        cliente.setCorreo(dto.correo());
        cliente.setDireccion(dto.direccion());
        return ClienteDTO.desde(clienteRepository.save(cliente));
    }

    @Transactional(readOnly = true)
    public List<PrecioClienteDTO> listarPrecios(String authorization, Long clienteId) {
        Empresa empresa = empresaAutenticada(authorization);
        Cliente cliente = clienteRepository.findByIdAndEmpresaNit(clienteId, empresa.getNit())
                .filter(c -> Boolean.TRUE.equals(c.getActivo()))
                .orElseThrow(() -> new IllegalArgumentException("Cliente no encontrado o inactivo en su empresa"));
        return precioClienteProductoRepository
                .findByClienteIdAndClienteEmpresaNitAndActivoTrueOrderByProductoNombreAsc(cliente.getId(), empresa.getNit())
                .stream()
                .map(this::mapPrecioCliente)
                .toList();
    }

    @Transactional
    public PrecioClienteDTO guardarPrecio(String authorization, Long clienteId, PrecioClienteRequestDTO dto) {
        Empresa empresa = empresaAdministradorAutenticada(authorization);
        Cliente cliente = clienteRepository.findByIdAndEmpresaNit(clienteId, empresa.getNit())
                .filter(c -> Boolean.TRUE.equals(c.getActivo()))
                .orElseThrow(() -> new IllegalArgumentException("Cliente no encontrado o inactivo en su empresa"));
        Producto producto = productoRepository.findByCodigoAndEmpresaNit(dto.productoId(), empresa.getNit())
                .filter(p -> Boolean.TRUE.equals(p.getActivo()))
                .orElseThrow(() -> new IllegalArgumentException("Producto no encontrado o inactivo en su empresa"));

        PrecioClienteProducto precio = precioClienteProductoRepository
                .findByClienteIdAndProductoCodigo(clienteId, producto.getCodigo())
                .orElseGet(PrecioClienteProducto::new);
        precio.setCliente(cliente);
        precio.setProducto(producto);
        precio.setPrecioVenta(dto.precio());
        precio.setActivo(true);
        return mapPrecioCliente(precioClienteProductoRepository.save(precio));
    }

    @Transactional
    public void quitarPrecio(String authorization, Long clienteId, Long productoId) {
        Empresa empresa = empresaAdministradorAutenticada(authorization);
        clienteRepository.findByIdAndEmpresaNit(clienteId, empresa.getNit())
                .filter(c -> Boolean.TRUE.equals(c.getActivo()))
                .orElseThrow(() -> new IllegalArgumentException("Cliente no encontrado o inactivo en su empresa"));
        Producto producto = productoRepository.findByCodigoAndEmpresaNit(productoId, empresa.getNit())
                .orElseThrow(() -> new IllegalArgumentException("Producto no encontrado en su empresa"));
        precioClienteProductoRepository.findByClienteIdAndProductoCodigo(clienteId, producto.getCodigo())
                .ifPresent(precio -> {
                    precio.setActivo(false);
                    precioClienteProductoRepository.save(precio);
                });
    }

    private PrecioClienteDTO mapPrecioCliente(PrecioClienteProducto precio) {
        return new PrecioClienteDTO(
                precio.getId(),
                precio.getCliente().getId(),
                precio.getProducto().getCodigo(),
                precio.getProducto().getNombre(),
                precio.getPrecioVenta(),
                precio.getActivo()
        );
    }

    private Empresa empresaAdministradorAutenticada(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw new IllegalArgumentException("Debe proporcionar un token de acceso");
        }
        var claims = jwtUtils.parseJwt(authorization.substring(7)).getBody();
        if (!"administrador".equals(claims.get("rol", String.class))) {
            throw new IllegalArgumentException("Solo un administrador puede modificar precios especiales");
        }
        Administrador admin = administradorRepository.findByCorreo(claims.getSubject())
                .orElseThrow(() -> new IllegalArgumentException("Administrador no encontrado"));
        if (admin.isEsSuperAdmin() || admin.getEmpresa() == null || admin.getEmpresa().getNit() == null) {
            throw new IllegalArgumentException("El administrador no tiene una empresa asociada");
        }
        return admin.getEmpresa();
    }

    @Transactional(readOnly = true)
    public Empresa empresaAutenticada(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw new IllegalArgumentException("Debe proporcionar un token de acceso");
        }
        var claims = jwtUtils.parseJwt(authorization.substring(7)).getBody();
        String rol = claims.get("rol", String.class);
        Empresa empresa;
        if ("administrador".equals(rol)) {
            // El directorio es empresarial, incluso para administradores limitados.
            // No se admite una empresa solicitada ni una excepcion para superadmin.
            empresa = administradorRepository.findByCorreo(claims.getSubject())
                    .orElseThrow(() -> new IllegalArgumentException("Administrador no encontrado"))
                    .getEmpresa();
        } else if ("vendedor".equals(rol) || "produccion".equals(rol)) {
            Vendedor vendedor = vendedorRepository.findByCorreo(claims.getSubject())
                    .orElseThrow(() -> new IllegalArgumentException("Vendedor no encontrado"));
            boolean produccion = vendedor.getTipoPerfil() == TipoPerfilVendedor.PRODUCCION;
            if (produccion != "produccion".equals(rol)) {
                throw new IllegalArgumentException("El perfil de la cuenta no corresponde al token");
            }
            empresa = vendedor.getEmpresa() != null ? vendedor.getEmpresa()
                    : vendedor.getSede() != null ? vendedor.getSede().getEmpresa() : null;
        } else {
            throw new IllegalArgumentException("No tiene permisos para gestionar clientes");
        }
        if (empresa == null || empresa.getNit() == null) {
            throw new IllegalArgumentException("El usuario no tiene una empresa asociada");
        }
        return empresa;
    }
}
